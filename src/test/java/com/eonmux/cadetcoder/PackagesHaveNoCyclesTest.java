package com.eonmux.cadetcoder;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.io.PrintWriter;
import java.io.StringWriter;
import java.net.URISyntaxException;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.spi.ToolProvider;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The packages of the program depend on each other in one direction only.
 *
 * <p>Each package, subpackages counted separately, sits in a layer, and a package may use the ones
 * below it but never one above. A cycle between packages means none of them can be understood,
 * tested or changed without the others; a package that reaches into the root reaches into the
 * composition root, which builds everything and so may depend on everything, but which nothing
 * may depend on in turn. A class below that needs something above it declares the interface it
 * needs and is handed an implementation by the composition root.</p>
 *
 * <p>The graph is read from the compiled classes by {@code jdeps}, run in this process, so it is
 * the graph the program actually has, imports and fully qualified names alike.</p>
 */
class PackagesHaveNoCyclesTest {

    /** The root package, which holds the composition root. */
    private static final String ROOT = "com.eonmux.cadetcoder";

    /** One edge of {@code jdeps -verbose:package}: the package, then a package it uses. */
    private static final Pattern EDGE = Pattern.compile(
            "^\\s+(com\\.eonmux\\.cadetcoder\\S*)\\s+->\\s+(com\\.eonmux\\.cadetcoder\\S*)\\s");

    /** Each package of the program, and the other packages of the program it uses. */
    private static Map<String, Set<String>> graph;

    @BeforeAll
    static void readTheGraph() throws URISyntaxException {
        graph = packageGraph(jdeps(classesDirectory()));
    }

    @Test
    void theGraphWasRead() {
        assertThat(graph).as("packages found in the compiled classes")
                         .containsKeys(ROOT, ROOT + ".commands", ROOT + ".util");
        assertThat(graph.get(ROOT)).as("the composition root's own dependencies").isNotEmpty();
    }

    @Test
    void noPackageDependsOnItselfThroughOthers() {
        assertThat(cycles(graph)).as("packages that depend on each other in a cycle").isEmpty();
    }

    @Test
    void nothingDependsOnTheCompositionRoot() {
        List<String> intoTheRoot = new ArrayList<>();
        graph.forEach((from, uses) -> {
            if (!from.equals(ROOT) && uses.contains(ROOT)) {
                intoTheRoot.add(from + " -> " + ROOT);
            }
        });
        assertThat(intoTheRoot).as("packages that depend on the composition root").isEmpty();
    }

    /** @return {@code target/classes}: where the program's own classes were compiled to */
    private static Path classesDirectory() throws URISyntaxException {
        return Path.of(Main.class.getProtectionDomain().getCodeSource().getLocation().toURI());
    }

    /** Runs {@code jdeps} on the classes, keeping only the program's own packages. */
    private static String jdeps(Path classes) {
        ToolProvider jdeps = ToolProvider.findFirst("jdeps").orElseThrow(
                () -> new AssertionError("jdeps is not in this runtime; run the tests on a JDK"));
        StringWriter out = new StringWriter();
        StringWriter err = new StringWriter();
        int exit = jdeps.run(new PrintWriter(out), new PrintWriter(err), "-verbose:package",
                             "-filter:none", "-e", "com\\.eonmux\\..*", classes.toString());
        assertThat(exit).as("jdeps exit code; it said: %s", err).isZero();
        return out.toString();
    }

    /** Parses {@code jdeps -verbose:package} into each package and the others it uses. */
    private static Map<String, Set<String>> packageGraph(String report) {
        Map<String, Set<String>> uses = new TreeMap<>();
        for (String line : report.split("\\R")) {
            Matcher edge = EDGE.matcher(line);
            if (edge.find()) {
                Set<String> used = uses.computeIfAbsent(edge.group(1), from -> new TreeSet<>());
                if (!edge.group(1).equals(edge.group(2))) {
                    used.add(edge.group(2));
                    uses.computeIfAbsent(edge.group(2), to -> new TreeSet<>());
                }
            }
        }
        return uses;
    }

    /** @return each set of packages that reach each other, as Tarjan's algorithm finds them */
    private static List<Set<String>> cycles(Map<String, Set<String>> uses) {
        return new StronglyConnected(uses).components().stream()
                                          .filter(component -> component.size() > 1)
                                          .toList();
    }

    /** Tarjan's algorithm for the strongly connected components of a graph. */
    private static final class StronglyConnected {

        private final Map<String, Set<String>> uses;
        private final Map<String, Integer>     index   = new HashMap<>();
        private final Map<String, Integer>     lowLink = new HashMap<>();
        private final Deque<String>            stack   = new ArrayDeque<>();
        private final Set<String>              onStack = new TreeSet<>();
        private final List<Set<String>>        found   = new ArrayList<>();

        StronglyConnected(Map<String, Set<String>> uses) {
            this.uses = uses;
        }

        List<Set<String>> components() {
            for (String node : uses.keySet()) {
                if (!index.containsKey(node)) {
                    visit(node);
                }
            }
            return found;
        }

        private void visit(String node) {
            index.put(node, index.size());
            lowLink.put(node, index.get(node));
            stack.push(node);
            onStack.add(node);
            for (String next : uses.getOrDefault(node, Set.of())) {
                if (!index.containsKey(next)) {
                    visit(next);
                    lowLink.put(node, Math.min(lowLink.get(node), lowLink.get(next)));
                } else if (onStack.contains(next)) {
                    lowLink.put(node, Math.min(lowLink.get(node), index.get(next)));
                }
            }
            if (lowLink.get(node).equals(index.get(node))) {
                found.add(popComponent(node));
            }
        }

        private Set<String> popComponent(String root) {
            Set<String> component = new TreeSet<>();
            String      member;
            do {
                member = stack.pop();
                onStack.remove(member);
                component.add(member);
            } while (!member.equals(root));
            return component;
        }
    }
}
