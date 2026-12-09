package com.eonmux.cadetcoder.harness.model.lang;

import java.util.ArrayDeque;
import java.util.Collection;
import java.util.Deque;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * The names in view at each point of a model, as it is being read.
 *
 * <p>Every name a model uses must already be a parameter, a local, a function it declares, or a
 * builtin. Nothing else exists, so a name outside these is refused while the model is read rather
 * than when it runs.</p>
 */
final class NameScopes {

    private final Set<String>        declaredFunctions;
    private final Deque<Set<String>> scopes = new ArrayDeque<>();

    /**
     * @param tokens the whole model, read for the functions it declares at the top level
     */
    NameScopes(List<Token> tokens) {
        this.declaredFunctions = declaredFunctionNames(tokens);
    }

    /**
     * Finds every top-level function name before any body is read, so functions may call each other
     * in either order.
     */
    private static Set<String> declaredFunctionNames(List<Token> tokens) {
        Set<String> names = new LinkedHashSet<>();
        int         depth = 0;
        for (int i = 0; i < tokens.size(); i++) {
            TokenType type = tokens.get(i).type();
            if (type == TokenType.LEFT_BRACE) {
                depth++;
            } else if (type == TokenType.RIGHT_BRACE) {
                depth--;
            } else if (depth == 0 && type == TokenType.FN
                       && i + 1 < tokens.size()
                       && tokens.get(i + 1).type() == TokenType.IDENTIFIER) {
                names.add(tokens.get(i + 1).text());
            }
        }
        return names;
    }

    /**
     * Opens a scope inside the current one.
     *
     * @param names what is in view from its start, such as parameters or a loop variable
     */
    void enter(Collection<String> names) {
        scopes.push(new LinkedHashSet<>(names));
    }

    /** Closes the innermost scope. */
    void leave() {
        scopes.pop();
    }

    /**
     * Brings a local into view for the rest of the innermost scope.
     *
     * @throws ModelSyntaxException if no function is being read
     */
    void declare(String name) {
        if (scopes.isEmpty()) {
            throw new ModelSyntaxException("a let must be inside a function");
        }
        scopes.peek().add(name);
    }

    /** Whether a name is a parameter or a local in view, which is what may be assigned to. */
    boolean isLocal(String name) {
        for (Set<String> scope : scopes) {
            if (scope.contains(name)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Refuses a name nothing in view answers to.
     *
     * @param token where the name was written
     * @throws ModelSyntaxException if it is not a local, a function of the model or a builtin
     */
    void require(Token token) {
        String name = token.text();
        if (declaredFunctions.contains(name) || Builtins.names().contains(name) || isLocal(name)) {
            return;
        }
        throw new ModelSyntaxException("unknown name '" + name + "'; a model can only use its own "
                                       + "parameters, locals, functions and the standard library",
                                       token.line(), token.column());
    }
}
