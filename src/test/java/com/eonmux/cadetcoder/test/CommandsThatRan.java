package com.eonmux.cadetcoder.test;

import com.eonmux.cadetcoder.commands.CommandRegistry;

import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Every command of a registry, stood in for by one that only records that it ran.
 *
 * <p>For a test about which action a run goes on to take rather than about what the action does:
 * the registry keeps every name, so a reply is parsed against the same command list as ever, and
 * dispatching through it reaches the stand-in instead of a command that would touch the project.
 * Each stand-in succeeds unless the test says it fails.</p>
 *
 * <p>Thread-safe: a run may dispatch from a worker thread while the test reads what ran.</p>
 */
public final class CommandsThatRan {

    private final List<String> ran     = new CopyOnWriteArrayList<>();
    private final Set<String>  failing = ConcurrentHashMap.newKeySet();

    private CommandsThatRan() {
    }

    /**
     * Puts a stand-in in place of every command {@code registry} holds.
     *
     * @param registry the registry whose commands are stood in for
     * @return what the stand-ins record
     */
    public static CommandsThatRan inPlaceOfEvery(CommandRegistry registry) {
        CommandsThatRan record = new CommandsThatRan();
        for (String name : List.copyOf(registry.getCommands().keySet())) {
            registry.register(name, record.standIn(name));
        }
        return record;
    }

    /**
     * Has the stand-in for {@code name} fail from now on.
     *
     * @param name the command that fails
     * @return this record
     */
    public CommandsThatRan failing(String name) {
        failing.add(name);
        return this;
    }

    /** @return each command that ran, in order, as its name and then its arguments */
    public List<String> lines() {
        return List.copyOf(ran);
    }

    private CommandRegistry.Command standIn(String name) {
        return new CommandRegistry.Command() {
            @Override
            public int execute(String[] args) {
                ran.add(args.length == 0 ? name : name + " " + String.join(" ", args));
                return failing.contains(name) ? 1 : 0;
            }

            @Override
            public String getUsage() {
                return name;
            }
        };
    }
}
