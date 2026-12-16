package app.mqttdiscover.ui.tour

import app.mqttdiscover.ui.RightTab

/**
 * The tour's stops in order (D45, spec §14); copy as in the mockup. [tab] is the right-pane tab the stop shows;
 * [columnsMenu] opens the tree's Columns menu while the stop shows (D47).
 */
enum class TourStop(val title: String, val text: String, val tab: RightTab? = null, val columnsMenu: Boolean = false) {
    WORKSPACES(
        "Workspaces",
        "Each tab is one profile with its own connection, topic tree and drafts. Open up to four and switch between them here.",
    ),
    CONNECTION(
        "Connection bar",
        "Pick a profile and connect. The chips show the MQTT version and how the client identifies itself. " +
            "Edit profiles… holds the broker, TLS or mTLS and certificate settings.",
    ),
    SUBSCRIPTIONS(
        "Subscriptions",
        "The profile’s filters subscribe when you connect. Add a filter for this session here; one the broker refuses shows the reason.",
    ),
    TREE(
        "Topic tree",
        "Every topic received so far, with counts, age and the latest payload. Search paths, select several rows, " +
            "and right-click to copy, export history or clear retained messages.",
    ),
    COLUMNS(
        "Tree columns",
        "Choose which columns the tree shows. Drag the line after Topic to set its width; double-click it for automatic. " +
            "Keep this layout saves it with the profile, otherwise every start begins fresh.",
        columnsMenu = true,
    ),
    INSPECT(
        "Inspect",
        "The selected topic’s latest message, its history and MQTT 5 properties. Changes compares two messages. " +
            "Payloads above 1 MB are view-only.",
        RightTab.INSPECT,
    ),
    PUBLISH(
        "Publish",
        "Write a message with QoS, retain and MQTT 5 properties. The bar next to Send always names the environment it goes to.",
        RightTab.PUBLISH,
    ),
    STATUS(
        "Status strip",
        "Message rate, history and memory use. Long jobs, such as clearing retained messages or exporting history, " +
            "report their progress here.",
    ),
}

enum class TourOrigin { WELCOME, ABOUT }

enum class TourEnd { DONE, SKIPPED, CREATE_PROFILE }
