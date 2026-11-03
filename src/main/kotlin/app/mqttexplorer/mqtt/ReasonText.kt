package app.mqttexplorer.mqtt

import com.hivemq.client.mqtt.mqtt5.message.Mqtt5ReasonCode

/** "NOT_AUTHORIZED" (0x87) → "Not authorized (0x87)". */
object ReasonText {
    fun of(code: Mqtt5ReasonCode): String = of((code as Enum<*>).name, code.code)

    fun of(name: String, code: Int): String =
        name.lowercase().replace('_', ' ').replaceFirstChar(Char::uppercase) + " (0x%02X)".format(code)
}
