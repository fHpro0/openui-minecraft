package dev.oui.paper;

import com.anthropic.client.AnthropicClient;
import com.anthropic.client.okhttp.AnthropicOkHttpClient;
import com.anthropic.core.http.StreamResponse;
import com.anthropic.models.beta.AnthropicBeta;
import com.anthropic.models.beta.messages.BetaOutputConfig;
import com.anthropic.models.beta.messages.BetaRawMessageStreamEvent;
import com.anthropic.models.beta.messages.MessageCreateParams;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.entity.Player;

import java.util.List;

/** The built-in model: Claude through the Anthropic SDK (loaded by Paper's library loader). */
final class Claude implements Model {

    private final OpenUIPlugin plugin;
    private final String apiKey;
    private final String model;
    private final BetaOutputConfig.Effort effort;
    private final long maxTokens;
    /** Built on the first request, so the server starts without credentials. */
    private AnthropicClient client;

    Claude(OpenUIPlugin plugin, String apiKey, String model, String effort, long maxTokens) {
        this.plugin = plugin;
        this.apiKey = apiKey;
        this.model = model;
        this.effort = switch (effort) {
            case "medium" -> BetaOutputConfig.Effort.MEDIUM;
            case "high" -> BetaOutputConfig.Effort.HIGH;
            default -> BetaOutputConfig.Effort.LOW;
        };
        this.maxTokens = maxTokens;
    }

    @Override public String name() { return model; }

    private synchronized AnthropicClient client() {
        if (client == null) {
            var builder = AnthropicOkHttpClient.builder().fromEnv();
            if (apiKey != null && !apiKey.isBlank()) builder.apiKey(apiKey);
            client = builder.build();
        }
        return client;
    }

    /** The plugin stops: open HTTP connections and their threads go (a hot reload would keep them). */
    synchronized void close() {
        if (client != null) client.close();
        client = null;
    }

    @Override
    public void respond(Player player, List<Turn> conversation, String systemPrompt, Reply reply) {
        var params = MessageCreateParams.builder()
            .model(model)
            .maxTokens(maxTokens)
            .system(systemPrompt)
            .outputConfig(BetaOutputConfig.builder().effort(effort).build())
            .fallbacksDefault()
            .addBeta(AnthropicBeta.SERVER_SIDE_FALLBACK_2026_07_01);
        for (Turn t : conversation) {
            if (t.user()) params.addUserMessage(t.text());
            else params.addAssistantMessage(t.text());
        }
        MessageCreateParams request = params.build();
        AnthropicClient c = client();
        Thread.ofVirtual().name("OpenUI-assistant-" + player.getName()).start(() -> {
            String stop = null;
            try (StreamResponse<BetaRawMessageStreamEvent> stream = c.beta().messages().createStreaming(request)) {
                for (var it = stream.stream().iterator(); it.hasNext(); ) {
                    // The wall closed, or another question replaced this answer: stop (closing the stream ends the request).
                    if (reply.cancelled()) return;
                    var event = it.next();
                    event.contentBlockDelta().flatMap(d -> d.delta().text()).ifPresent(t -> reply.push(t.text()));
                    var reason = event.messageDelta().flatMap(d -> d.delta().stopReason());
                    if (reason.isPresent()) stop = reason.get().toString();
                }
                if (reply.cancelled()) return;
                reply.end();
                Component note = "refusal".equals(stop) ? Component.text("The model declined this request.", NamedTextColor.RED)
                    : "max_tokens".equals(stop) ? Component.text("The answer was cut off (max-tokens in config.yml).", NamedTextColor.GOLD) : null;
                if (note != null) plugin.run(player, () -> player.sendMessage(note));
            } catch (Throwable e) {
                if (reply.cancelled()) return;
                plugin.getLogger().warning("assistant request failed: " + e);
                reply.fail(e instanceof com.anthropic.errors.UnauthorizedException
                    ? "No Anthropic credentials. Set anthropic-api-key in plugins/OpenUI/config.yml."
                    : String.valueOf(e.getMessage()));
            }
        });
    }
}
