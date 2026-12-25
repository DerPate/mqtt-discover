package app.mqttdiscover.publisher

import java.nio.file.Path

/** Asks the user for a payload file to load or a place to save one; null when cancelled (design §3.5). */
interface PayloadFileChooser {
    suspend fun chooseLoad(): Path?

    suspend fun chooseSave(suggested: String): Path?

    companion object {
        /** Never chooses anything: for tests and load runs, which never open a native dialog. */
        val NONE: PayloadFileChooser = object : PayloadFileChooser {
            override suspend fun chooseLoad(): Path? = null

            override suspend fun chooseSave(suggested: String): Path? = null
        }
    }
}
