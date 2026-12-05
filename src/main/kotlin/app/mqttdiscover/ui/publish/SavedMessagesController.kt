package app.mqttdiscover.ui.publish

import app.mqttdiscover.publisher.SavedIndex
import app.mqttdiscover.publisher.SavedMessage
import app.mqttdiscover.publisher.SavedMessageException
import app.mqttdiscover.publisher.SavedMessageStore
import app.mqttdiscover.publisher.delete
import app.mqttdiscover.runtime.PreviewText
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** "Save draft as…" ([renameId] null) or "Rename" of one saved message; [error] stays until the next submit. */
data class NamePrompt(val title: String, val initial: String, val renameId: String? = null, val error: String? = null)

/**
 * Saved messages of this workspace's profile (design §3.6): Save draft as, Load draft, Rename and Delete over the
 * application-wide [store]. Loading fills only this workspace's draft through the ticketed path and never sends.
 */
class SavedMessagesController(
    private val store: SavedMessageStore,
    private val publisher: PublisherController,
    private val scope: CoroutineScope,
    /** Current profile id and display name, or null when the workspace has none. */
    private val profile: () -> Pair<String, String>?,
    private val notify: (String) -> Unit,
    private val io: CoroutineDispatcher = Dispatchers.IO,
) {
    private val _prompt = MutableStateFlow<NamePrompt?>(null)
    val prompt: StateFlow<NamePrompt?> = _prompt.asStateFlow()
    private val _messages = MutableStateFlow<List<LibraryRow>>(emptyList())

    /** This profile's saved messages for the library dialog. */
    val messages: StateFlow<List<LibraryRow>> = _messages.asStateFlow()

    init {
        refresh()
    }

    fun refresh() {
        scope.launch(io) { publishRows() }
    }

    fun openSave() {
        _prompt.value = NamePrompt("Name this saved message", "")
    }

    fun openRename(id: String, current: String) {
        _prompt.value = NamePrompt("New message name", current, renameId = id)
    }

    fun cancel() {
        _prompt.value = null
    }

    fun submit(name: String) {
        val request = _prompt.value ?: return
        val (profileId, profileName) = profile() ?: return
        val draft = publisher.draft.value
        scope.launch(io) {
            try {
                val trimmed = name.trim()
                if (request.renameId != null) {
                    store.rename(request.renameId, trimmed)
                } else {
                    val message = SavedMessage.fromDraft(draft, profileId, trimmed)
                        ?: throw SavedMessageException("Only a valid payload within the edit limit can be saved.")
                    store.save(message)
                    notify("Message saved for $profileName.")
                }
                _prompt.value = null
            } catch (e: SavedMessageException) {
                _prompt.value = request.copy(error = e.message)
            }
            publishRows()
        }
    }

    fun delete(id: String) {
        scope.launch(io) {
            try {
                store.delete(id)
            } catch (e: SavedMessageException) {
                notify(e.message.orEmpty())
            }
            publishRows()
        }
    }

    /** The ticket is taken now, so an edit made while the message is read wins over the load. */
    fun load(id: String) {
        val ticket = publisher.payloadTicket
        scope.launch(io) {
            val message = try {
                store.load(id)
            } catch (e: SavedMessageException) {
                notify(e.message.orEmpty())
                return@launch
            } ?: return@launch
            val draft = message.toDraft(publisher.draft.value, publisher.editLimitBytes)
            if (!publisher.loadDraft(draft, ticket)) notify("The draft changed while the message was loading. Nothing was replaced.")
        }
    }

    private fun publishRows() {
        val profileId = profile()?.first
        _messages.value = when (val index = store.loadIndex()) {
            is SavedIndex.Loaded -> index.messages.filter { it.profileId == profileId }.map {
                LibraryRow(
                    it.id,
                    it.name,
                    "${it.topic} · ${PreviewText.sizeLabel(it.bytes.toLong())} · QoS ${it.qos.code}",
                    loadable = true,
                )
            }

            is SavedIndex.Unsupported, is SavedIndex.Malformed -> emptyList()
        }
    }
}
