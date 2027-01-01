package com.snowrun.mobile;

/** UI only. Android controls service binding and the service enforces consent independently. */
enum AccessSetup {
    CONSENT("Read the disclosure first. Without consent the service turns itself off."),
    OFF(
            "In Accessibility, find Snow Run Mobile controls under Installed or Downloaded apps."
                    + " Turn on the top switch."),
    WAITING(
            "Accessibility is enabled but disconnected. If it stays disconnected, open"
                + " Accessibility settings and switch Snow Run Mobile controls off and back on."),
    FAILED("Snow Run could not load its game images. Turn the service off and try again."),
    READY("Accessibility connected");

    enum Connection {
        IDLE,
        CONNECTED,
        FAILED
    }

    final String message;

    AccessSetup(String message) {
        this.message = message;
    }

    boolean canOpenSettings() {
        return this != CONSENT;
    }

    static AccessSetup evaluate(boolean agreed, boolean listed, Connection connection) {
        if (!agreed) return CONSENT;
        if (connection == Connection.FAILED) return FAILED;
        if (connection == Connection.CONNECTED) return READY;
        return listed ? WAITING : OFF;
    }
}
