package com.osuserverlist.bjar.plugin.api;

import java.util.List;
import java.util.function.Consumer;

/** A chat command of a plugin. */
@FunctionalInterface
public interface BanchoCommand {

    /**
     * @param args  the words after the command
     * @param reply answers in the chat the command was typed in
     */
    void run(BanchoPlayer sender, List<String> args, Consumer<String> reply);
}
