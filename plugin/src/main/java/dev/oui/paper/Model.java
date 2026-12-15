package dev.oui.paper;

import org.bukkit.entity.Player;

import java.util.List;

/**
 * What answers the assistant ({@code /oui ask}, the terminal, {@code @ToAssistant} clicks): any
 * model that writes OpenUI Lang. Built in is Claude (config {@code anthropic-api-key}); another
 * plugin can bring its own with {@link OpenUIPlugin#setModel}: another provider, a local model, a
 * scripted one. The renderer keeps the conversation, streams the reply onto the wall and turns
 * clicks into the next user turn.
 *
 * <pre>{@code
 * oui.setModel((player, conversation, systemPrompt, reply) -> Thread.ofVirtual().start(() -> {
 *     for (String chunk : myLlm.stream(systemPrompt, conversation)) {
 *         if (reply.cancelled()) return;
 *         reply.push(chunk);
 *     }
 *     reply.end();
 * }));
 * }</pre>
 */
@FunctionalInterface
public interface Model {

    /** One turn of a conversation: the player's request or click (user), or an earlier answer. */
    record Turn(boolean user, String text) {}

    /** Where a model writes its answer. Every method may be called from any thread. */
    interface Reply {
        /** The next piece of the program, as it arrives. */
        void push(String chunk);

        /** The answer is complete. */
        void end();

        /** The answer failed: the wall shows the message instead. */
        void fail(String message);

        /** True once nobody waits for this answer (the wall closed or moved on, the player left, or it ended): stop early. */
        boolean cancelled();
    }

    /**
     * Answers the conversation (the last turn is the player's). Called on the player's thread,
     * which it must not block: stream from another thread or a scheduler.
     *
     * @param conversation the turns so far, oldest first (a copy; long talks are trimmed)
     * @param systemPrompt the OpenUI Lang guide for this server's components and tools
     */
    void respond(Player player, List<Turn> conversation, String systemPrompt, Reply reply);

    /** A short name for players and logs, e.g. "claude-opus-5-5". */
    default String name() { return getClass().getSimpleName(); }
}
