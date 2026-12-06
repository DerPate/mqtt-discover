package app.mqttdiscover.mqtt

import app.mqttdiscover.core.Generation
import app.mqttdiscover.core.MessageRecord
import app.mqttdiscover.profiles.EnvironmentProfile
import app.mqttdiscover.profiles.IdentityReference
import app.mqttdiscover.profiles.SecurityMode
import app.mqttdiscover.profiles.Transport
import app.mqttdiscover.profiles.encrypted
import app.mqttdiscover.profiles.isLocalHost
import app.mqttdiscover.tls.TlsError
import app.mqttdiscover.tls.TlsException
import app.mqttdiscover.tls.TlsMaterial
import app.mqttdiscover.tls.TlsMaterialLoader
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.DelicateCoroutinesApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.jboss.logging.Logger
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicLong
import kotlin.time.Duration.Companion.seconds

/**
 * Owns the single active broker connection. Every state transition runs as an operation serialized by [lock];
 * network waits happen outside the lock in a session job whose result is posted back and discarded when a newer
 * session (disconnect, switch, reconnect) has started in the meantime.
 */
class ConnectionManager(
    private val factory: MqttConnectionFactory,
    private val tls: TlsMaterialLoader,
    private val secrets: SessionSecrets,
    private val scope: CoroutineScope,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val identity: IdentityGate? = null,
) {
    private val _state = MutableStateFlow<ConnectionState>(ConnectionState.Disconnected)
    val state: StateFlow<ConnectionState> = _state.asStateFlow()

    private val _generation = MutableStateFlow(Generation(1))
    val generation: StateFlow<Generation> = _generation.asStateFlow()

    private val _workspaceResets = MutableSharedFlow<Generation>(extraBufferCapacity = 16)
    val workspaceResets: SharedFlow<Generation> = _workspaceResets.asSharedFlow()

    private val _connection = MutableStateFlow<MqttConnection?>(null)

    /** The usable connection, or `null`. Connections compare by identity, so every new one is emitted even after a quick reconnect. */
    val connection: StateFlow<MqttConnection?> = _connection.asStateFlow()
    val activeConnection: MqttConnection? get() = _connection.value

    private val _session = MutableStateFlow<ActiveSession?>(null)

    /**
     * The usable connection together with its CONNACK session-present flag and session key, set in one step before
     * [connection], so subscription reconciliation never pairs a connection with another attempt's CONNACK (§3.7).
     */
    val session: StateFlow<ActiveSession?> = _session.asStateFlow()

    private var nextAttemptId = 0L

    @Volatile private var currentLink: Link? = null

    /** Identifies the usable transport; automatic recovery creates a new attempt in the same generation. */
    val attemptId: Long? get() {
        val link = currentLink ?: return null
        val usable = activeConnection ?: return null
        return link.id.takeIf { link.connection === usable }
    }

    private val dropped = AtomicLong()
    val droppedLateMessages: Long get() = dropped.get()

    private val sinks = CopyOnWriteArrayList<(MessageRecord) -> Unit>()
    private val lock = Mutex()

    // Guarded by lock.
    private var closed = false
    private var profile: EnvironmentProfile? = null
    private var sessionId = 0L
    private var sessionJob: Job? = null
    private var established: Established? = null
    private var lease: AutoCloseable? = null

    private class Established(val material: TlsMaterial?, val username: String?, val password: CharArray?, val backoff: BackoffPolicy)

    fun addMessageSink(sink: (MessageRecord) -> Unit) {
        sinks += sink
    }

    fun connect(profile: EnvironmentProfile) = op {
        val previous = this.profile
        start(profile, newGeneration = previous != null && previous.id != profile.id)
    }

    fun switchTo(profile: EnvironmentProfile) = op { start(profile, newGeneration = true) }

    fun disconnect() = op {
        _state.value = ConnectionState.Disconnecting
        endSession()
        settle(ConnectionState.Disconnected)
        profile?.let { LOG.infof("Disconnected from %s", it.name) }
    }

    /** Stops any pending connection or recovery before the workspace cancels and joins its child jobs. */
    internal suspend fun close() {
        val pending = lock.withLock {
            closed = true
            val pending = sessionJob
            endSession()
            sinks.clear()
            settle(ConnectionState.Disconnected)
            pending
        }
        pending?.join()
    }

    fun provideSecret(profileId: String, kind: SecretKind, value: CharArray) = op {
        val p = profile
        val s = _state.value
        if (p == null || p.id != profileId || s !is ConnectionState.SecretRequired || s.kind != kind) return@op
        secrets.put(SecretIdentity.of(p), kind, value)
        start(p, newGeneration = false)
    }

    fun cancelSecretPrompt() = op {
        if (_state.value !is ConnectionState.SecretRequired) return@op
        endSession()
        settle(ConnectionState.Disconnected)
    }

    // UNDISPATCHED keeps lock acquisition in call order; Mutex is fair, so operations apply FIFO.
    private fun op(block: suspend () -> Unit) {
        scope.launch(start = CoroutineStart.UNDISPATCHED) { lock.withLock { if (!closed) block() } }
    }

    private fun start(p: EnvironmentProfile, newGeneration: Boolean) {
        // The new claim comes first, so a repeated Connect never lets go of an identity it still uses.
        val claim = identity?.acquire(p)
        endSession()
        lease?.close()
        lease = (claim as? IdentityClaim.Granted)?.lease
        if (claim is IdentityClaim.Taken) {
            profile = p
            LOG.warnf("Connecting to %s refused: client ID already in use by another workspace", p.name)
            settle(ConnectionState.Error(p.id, ConnectError.ClientIdInUse(claim.message)))
            return
        }
        if (newGeneration) {
            val next = _generation.value.next()
            _generation.value = next
            _workspaceResets.tryEmit(next)
        }
        profile = p
        LOG.infof("Connecting to %s:%d (%s, %s, generation %d)", p.host, p.port, p.name, p.version, _generation.value.value)
        _state.value = ConnectionState.Connecting(p.id)
        val sid = sessionId
        val gen = _generation.value
        sessionJob = scope.launch { establishAndConnect(sid, p, gen) }
    }

    private fun endSession() {
        disposeCredentials()
        sessionId++
        currentLink = null
        sessionJob?.cancel()
        sessionJob = null
        _connection.value?.let(::closeQuietly)
        _session.value = null
        _connection.value = null
    }

    /** Disconnected and Error end the attempt: the client identity is free for another workspace again. */
    private fun settle(next: ConnectionState) {
        if (next == ConnectionState.Disconnected || next is ConnectionState.Error) {
            lease?.close()
            lease = null
        }
        _state.value = next
    }

    private fun disposeCredentials() {
        established?.password?.fill('\u0000')
        established = null
    }

    @OptIn(DelicateCoroutinesApi::class)
    private fun closeQuietly(c: MqttConnection) {
        scope.launch(start = CoroutineStart.ATOMIC) {
            withContext(NonCancellable) { withTimeoutOrNull(DISCONNECT_TIMEOUT_MS) { runCatching { c.disconnect() } } }
        }
    }

    private suspend fun establishAndConnect(sid: Long, p: EnvironmentProfile, gen: Generation) {
        val secretKind = if (p.identity is IdentityReference.Pkcs12) SecretKind.BUNDLE_PASSWORD else SecretKind.KEY_PASSWORD
        val material = try {
            loadTls(p, secretKind)
        } catch (e: TlsException) {
            val next = when (val err = e.error) {
                is TlsError.PasswordRequired -> ConnectionState.SecretRequired(p.id, secretKind, err.path, null).also {
                    LOG.infof("%s needs a password for %s", p.name, err.path)
                }

                is TlsError.WrongPassword -> {
                    secrets.remove(SecretIdentity.of(p), secretKind)
                    LOG.warnf("Wrong password for %s (%s)", err.path, p.name)
                    ConnectionState.SecretRequired(p.id, secretKind, err.path, err.message)
                }

                else -> ConnectionState.Error(p.id, ConnectError.Tls(err)).also {
                    LOG.warnf("TLS material for %s rejected: %s", p.name, err.message)
                }
            }
            post(sid) { settle(next) }
            return
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            LOG.warnf(e, "Connecting to %s failed", p.name)
            post(sid) { settle(ConnectionState.Error(p.id, ConnectError.Other(e.message ?: e.javaClass.simpleName))) }
            return
        }
        val password = p.username?.let {
            secrets.get(SecretIdentity.of(p), SecretKind.USERNAME_PASSWORD) ?: run {
                post(sid) { _state.value = ConnectionState.SecretRequired(p.id, SecretKind.USERNAME_PASSWORD, null, null) }
                return
            }
        }
        val est = Established(material, p.username, password, BackoffPolicy.from(p.options))
        post(sid, onStale = { password?.fill('\u0000') }) { established = est }
        attempt(sid, p, gen, est, reconnectAttempt = 0)
    }

    private suspend fun loadTls(p: EnvironmentProfile, secretKind: SecretKind): TlsMaterial? {
        if (p.security == SecurityMode.NONE) return null
        val secret = if (p.security == SecurityMode.MTLS) secrets.get(SecretIdentity.of(p), secretKind) else null
        return try {
            withContext(ioDispatcher) { tls.load(p, secret) }
        } finally {
            secret?.fill('\u0000')
        }
    }

    private suspend fun attempt(sid: Long, p: EnvironmentProfile, gen: Generation, est: Established, reconnectAttempt: Int) {
        val link = lock.withLock {
            if (sid != sessionId) return
            Link(gen, ++nextAttemptId).also { currentLink = it }
        }
        val c = factory.create(p, est.material, gen, est.username, est.password, link)
        link.connection = c
        val result = try {
            val mode = if (reconnectAttempt == 0) ConnectionAttemptMode.EXPLICIT else ConnectionAttemptMode.RECOVERY
            withTimeoutOrNull(p.options.connectTimeoutSeconds.seconds) { c.connect(mode) } ?: ConnectResult.Failed(ConnectError.Timeout)
        } catch (e: CancellationException) {
            closeQuietly(c)
            throw e
        }
        post(sid, onStale = { closeQuietly(c) }) {
            when (result) {
                is ConnectResult.Connected -> {
                    if (link.lost) {
                        currentLink = null
                        // The loss arrived before this result was applied, so onLost could not recognise the connection.
                        closeQuietly(c)
                        scheduleReconnect(p, gen, est, reconnectAttempt + 1)
                    } else {
                        _session.value = ActiveSession(c, result.sessionPresent, SessionKey.of(p.host, p.port, p.clientId))
                        _connection.value = c
                        _state.value =
                            ConnectionState.Connected(
                                p.id,
                                c.version,
                                result.capabilities,
                                unencryptedRemote =
                                !p.encrypted && !isLocalHost(p.host),
                                live = LiveConnectionInfo.of(p, c.version, result),
                                sessionPresent = result.sessionPresent,
                            )
                        LOG.infof("Connected to %s (%s:%d, %s, %s, %s)", p.name, p.host, p.port, c.version, transportName(p), p.security)
                    }
                }

                is ConnectResult.Failed -> {
                    currentLink = null
                    closeQuietly(c)
                    onFailed(p, gen, est, reconnectAttempt, result.error)
                }
            }
        }
    }

    /** Runs inside [post]: rejected credentials ask again, recovery continues within its budget, anything else ends the session. */
    private fun onFailed(p: EnvironmentProfile, gen: Generation, est: Established, reconnectAttempt: Int, error: ConnectError) {
        LOG.warnf("Connection to %s failed: %s", p.name, error.message)
        if (reconnectAttempt == 0 && p.username != null && error is ConnectError.Refused && error.credentialsRejected) {
            disposeCredentials()
            secrets.remove(SecretIdentity.of(p), SecretKind.USERNAME_PASSWORD)
            _state.value = ConnectionState.SecretRequired(p.id, SecretKind.USERNAME_PASSWORD, null, error.message)
        } else if (reconnectAttempt in 1 until est.backoff.maxAttempts) {
            scheduleReconnect(p, gen, est, reconnectAttempt + 1)
        } else {
            disposeCredentials()
            settle(ConnectionState.Error(p.id, error))
        }
    }

    private fun scheduleReconnect(p: EnvironmentProfile, gen: Generation, est: Established, attemptNo: Int) {
        if (!p.options.autoReconnect || attemptNo > est.backoff.maxAttempts) {
            disposeCredentials()
            settle(ConnectionState.Disconnected)
            return
        }
        val wait = est.backoff.delayFor(attemptNo)
        LOG.infof("Reconnecting to %s: attempt %d in %d ms", p.name, attemptNo, wait)
        _state.value = ConnectionState.Reconnecting(p.id, attemptNo, wait)
        val sid = sessionId
        sessionJob = scope.launch {
            delay(wait)
            attempt(sid, p, gen, est, attemptNo)
        }
    }

    private fun onLost(c: MqttConnection) = op {
        if (_connection.value !== c) return@op
        _session.value = null
        currentLink = null
        _connection.value = null
        val p = profile ?: return@op
        LOG.warnf("Connection to %s lost", p.name)
        val est = established ?: return@op
        sessionId++
        scheduleReconnect(p, _generation.value, est, 1)
    }

    /** Applies [block] under the lock only if session [sid] is still current; otherwise runs [onStale]. */
    private suspend fun post(sid: Long, onStale: () -> Unit = {}, block: () -> Unit) = withContext(NonCancellable) {
        lock.withLock { if (sid == sessionId) block() else onStale() }
    }

    private inner class Link(private val gen: Generation, val id: Long) : ConnectionListener {
        @Volatile
        var connection: MqttConnection? = null

        @Volatile
        var lost = false

        override fun onMessage(record: MessageRecord) {
            if (this === currentLink && record.generation == gen) sinks.forEach { it(record) } else dropped.incrementAndGet()
        }

        override fun onConnectionLost(cause: Throwable?) {
            lost = true
            connection?.let(::onLost)
        }
    }
}

private const val DISCONNECT_TIMEOUT_MS = 2_000L

private val LOG: Logger = Logger.getLogger(ConnectionManager::class.java)

private fun transportName(p: EnvironmentProfile) = if (p.transport is Transport.WebSocket) "WebSocket" else "TCP"

/** One established connection; identity-compared, so every reconnect is a new value. */
class ActiveSession(val connection: MqttConnection, val sessionPresent: Boolean, val key: SessionKey)
