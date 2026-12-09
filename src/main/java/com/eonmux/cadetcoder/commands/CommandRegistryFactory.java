package com.eonmux.cadetcoder.commands;


/**
 * Makes a registry that holds every command, each one a new instance.
 *
 * <p>Given to what runs commands in a registry of its own rather than in the one it is registered
 * in: a worker's agent, a script run by {@code execute}, a shell opened by {@code shell}. A command
 * holds the state of the run it is in, so two runs that shared instances would share that state.</p>
 *
 * <p>Implementations are thread-safe: workers make their registries on threads of their own.</p>
 */
@FunctionalInterface
public interface CommandRegistryFactory {

    /**
     * Makes a registry and fills it.
     *
     * @return a new registry holding a new instance of every command
     */
    CommandRegistry newRegistry();
}
