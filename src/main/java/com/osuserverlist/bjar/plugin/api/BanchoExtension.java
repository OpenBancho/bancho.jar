package com.osuserverlist.bjar.plugin.api;

import org.pf4j.ExtensionPoint;

/**
 * The bancho.jar part of a plugin.
 *
 * <p>Annotate the class with {@code @org.pf4j.Extension} and give it a public no-arg constructor. One jar may also carry
 * a part for lazer.jar and one for koneko-web; every server starts only its own.</p>
 */
public interface BanchoExtension extends ExtensionPoint {

    /**
     * Declares everything the plugin adds. Called once, before the server accepts connections. If this throws, nothing of
     * this extension is used and the server starts without it.
     */
    void register(BanchoPluginRegistry registry) throws Exception;

    /** Called when the server stops. */
    default void onStop() {
    }
}
