package com.appine.sidebar;

/** Actions a sidebar panel may ask the host Activity to perform. */
public interface Host {

    /** Send a command to the active terminal session, creating one when needed. */
    void runInTerminal(String command);

    /** Send a command, optionally appending Enter. */
    default void runInTerminal(String command, boolean enter) {
        runInTerminal(command);
    }

    /** Short user feedback. */
    void toast(String text);

    /** Number of open terminal sessions, -1 when unknown. */
    int sessionCount();

    /** Run a command in the Ubuntu sandbox and return its output asynchronously. */
    void runCommand(String command, java.util.function.BiConsumer<Integer, String> callback);

    /** Start a detached command; background children survive after the shell exits. */
    default void runDetached(String command) {
    }
}
