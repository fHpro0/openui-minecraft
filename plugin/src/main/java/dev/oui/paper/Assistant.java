package dev.oui.paper;

import dev.oui.lang.Js;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.regex.Pattern;

/**
 * The conversation behind {@code /oui ask} and {@code @ToAssistant}: streams a {@link Model}'s
 * OpenUI Lang straight onto a wall, and turns clicks into the next user turn (prompt.md, section
 * 6.3). Which model answers is the plugin's choice (Claude, or one another plugin set).
 */
final class Assistant {

    /** The turns of one wall's conversation, and the screen it started from (null: none to go back to). */
    private record Talk(List<Model.Turn> turns, String home) {}

    private final OpenUIPlugin plugin;
    private final Map<String, Talk> talks = new ConcurrentHashMap<>();

    Assistant(OpenUIPlugin plugin) { this.plugin = plugin; }

    /** A fresh conversation: the player's request becomes the first user turn. */
    void ask(Player player, String prompt, Wall wall) {
        Talk talk = new Talk(new ArrayList<>(), null);
        talk.turns.add(new Model.Turn(true, prompt));
        talks.put(OpenUIPlugin.key(wall), talk);
        respond(player, talk, wall);
    }

    /** A {@code continue_conversation} event from the wall's current screen or answer. */
    void onEvent(Player player, Map<String, Object> event, Wall wall) {
        // A click on a screen file starts a talk (opening the screen ended the old one); "back" returns there.
        Session from = wall.session();
        String home = from != null && from.source.startsWith("screen:") ? from.source.substring(7) : null;
        Talk talk = talks.computeIfAbsent(OpenUIPlugin.key(wall), k -> new Talk(new ArrayList<>(), home));
        String message = Js.toStr(event.get("humanFriendlyMessage"));
        List<Object> context = new ArrayList<>();
        context.add("User clicked: " + message);
        context.add(event.get("formState"));
        if (event.get("params") instanceof Map<?, ?> p && p.containsKey("context")) context.add(p.get("context"));
        talk.turns.add(new Model.Turn(true, message + "\ncontext and form values = " + JsonOut.compact(context)));
        respond(player, talk, wall);
    }

    void forget(String wallKey) { talks.remove(wallKey); }

    void forgetAll(Player player) { talks.keySet().removeIf(k -> k.startsWith(player.getUniqueId().toString())); }

    /** Turns sent along at most: the first request, then the latest exchanges (a long talk would grow without end). */
    private static final int MAX_TURNS = 21;

    private void respond(Player player, Talk talk, Wall wall) {
        List<Model.Turn> turns = talk.turns;
        // Drop the oldest answer and click together, so turns still alternate and the request stays first.
        while (turns.size() > MAX_TURNS && turns.size() > 2) { turns.remove(1); turns.remove(1); }
        Model model = plugin.model();
        Session session = plugin.open(wall, "assistant");
        session.onAssistant = ev -> onEvent(player, ev, wall);
        session.back = talk.home;
        session.beginStream();
        Answer answer = new Answer(player, session, turns);
        try {
            model.respond(player, List.copyOf(turns), plugin.systemPrompt(), answer);
        } catch (RuntimeException e) {
            answer.fail(String.valueOf(e.getMessage()));
        }
    }

    /**
     * One answer streaming onto a session. Models call it from any thread; everything it changes
     * (the turns, the session) is changed on the player's thread, in the order the calls came.
     */
    private final class Answer implements Model.Reply {
        private final Player player;
        private final Session session;
        private final List<Model.Turn> turns;
        private final AtomicBoolean done = new AtomicBoolean();
        private final StringBuilder text = new StringBuilder();
        private final Preamble preamble = new Preamble();

        Answer(Player player, Session session, List<Model.Turn> turns) {
            this.player = player;
            this.session = session;
            this.turns = turns;
        }

        @Override
        public void push(String chunk) {
            if (chunk == null || chunk.isEmpty() || done.get()) return;
            plugin.run(player, () -> {
                if (session.disposed()) return;
                text.append(chunk);
                String code = preamble.feed(chunk);
                if (!code.isEmpty()) session.push(code);
            });
        }

        @Override
        public void end() {
            if (!done.compareAndSet(false, true)) return;
            plugin.run(player, () -> {
                if (session.disposed()) return; // a newer turn may be last by now
                turns.add(new Model.Turn(false, text.toString()));
                String rest = preamble.end();
                if (!rest.isEmpty()) session.push(rest);
                session.endStream();
            });
        }

        @Override
        public void fail(String message) {
            if (!done.compareAndSet(false, true)) return;
            plugin.run(player, () -> {
                if (session.disposed()) return;
                if (!turns.isEmpty() && turns.getLast().user()) turns.removeLast();
                session.setProgram(Session.notice("Assistant unavailable", message, null));
            });
        }

        @Override
        public boolean cancelled() { return done.get() || session.disposed() || !player.isOnline(); }
    }

    /**
     * Drops what a model writes before its program ("Here is your screen:"), as it arrives: lines
     * up to the first one that starts a statement, a comment or a code fence. From there on
     * everything passes untouched; a line is held back only until it shows which it is.
     */
    static final class Preamble {
        private static final Pattern CODE = Pattern.compile("^[ \\t\\r]*(\\$?[A-Za-z_]\\w*[ \\t]*=(?!=)|```|#|//)");

        private boolean code;
        private final StringBuilder line = new StringBuilder();
        private final StringBuilder dropped = new StringBuilder();

        String feed(String chunk) {
            if (code) return chunk;
            line.append(chunk);
            while (true) {
                if (CODE.matcher(line).find()) {
                    code = true;
                    String out = line.toString();
                    line.setLength(0);
                    return out;
                }
                int nl = line.indexOf("\n");
                if (nl < 0) return "";
                dropped.append(line, 0, nl + 1);
                line.delete(0, nl + 1);
            }
        }

        /**
         * The stream ended. Nothing looked like a program: all of it goes to the parser after all,
         * which then reports it (a refusal, an explanation) instead of showing an empty wall.
         */
        String end() {
            if (code) return "";
            String all = dropped.append(line).toString();
            line.setLength(0);
            dropped.setLength(0);
            return all;
        }
    }
}
