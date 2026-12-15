package dev.oui.lang;

import java.util.List;
import java.util.Map;

/**
 * One parse of a program: the entry's element tree (or a runtime entry expression such as
 * {@code $t ? A : B}), parse metadata, state defaults, and the query and mutation statements.
 */
public record ParseResult(
    Element root,
    Node rootExpression,
    boolean incomplete,
    List<String> unresolved,
    List<String> orphaned,
    int statementCount,
    List<OuiError> errors,
    Map<String, Object> stateDeclarations,
    List<QueryStatement> queries,
    List<MutationStatement> mutations,
    /** The parsed statements by name, after deduplication. */
    Map<String, Node> statements,
    /** True for a stream that has not ended: queries and mutations must not run yet (section 4, rule 6). */
    boolean streaming
) {
    public record QueryStatement(String statementId, Node tool, Node args, Node defaults, Node refresh,
                                 List<String> deps, List<String> waitFor) {}

    public record MutationStatement(String statementId, Node tool, Node args) {}

    static ParseResult empty(boolean incomplete) {
        return new ParseResult(null, null, incomplete, List.of(), List.of(), 0, List.of(), Map.of(), List.of(), List.of(), Map.of(), false);
    }

    ParseResult asStreaming() {
        return new ParseResult(root, rootExpression, incomplete, unresolved, orphaned, statementCount, errors, stateDeclarations,
            queries, mutations, statements, true);
    }

    public QueryStatement query(String id) {
        for (QueryStatement q : queries) if (q.statementId().equals(id)) return q;
        return null;
    }

    public MutationStatement mutation(String id) {
        for (MutationStatement m : mutations) if (m.statementId().equals(id)) return m;
        return null;
    }
}
