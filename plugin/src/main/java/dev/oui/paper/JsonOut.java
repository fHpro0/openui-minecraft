package dev.oui.paper;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;

/** Pretty JSON for files the plugin writes (Gson ships with Paper). */
final class JsonOut {
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();

    private JsonOut() {}

    private static final Gson COMPACT = new GsonBuilder().disableHtmlEscaping().serializeNulls().create();

    static String compact(Object value) {
        return COMPACT.toJson(value);
    }

    static String stringify(Object value) {
        return GSON.toJson(value);
    }
}
