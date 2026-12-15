package dev.oui.lang;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.JsonPrimitive;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** JSON to plain Java values (numbers as Double), and back to text. Test helper. */
final class Json {
    private Json() {}

    static Object parse(String text) {
        return convert(JsonParser.parseString(text));
    }

    static Object convert(JsonElement e) {
        if (e == null || e.isJsonNull()) return null;
        if (e.isJsonPrimitive()) {
            JsonPrimitive p = e.getAsJsonPrimitive();
            if (p.isBoolean()) return p.getAsBoolean();
            if (p.isNumber()) return p.getAsDouble();
            return p.getAsString();
        }
        if (e.isJsonArray()) {
            List<Object> out = new ArrayList<>();
            for (JsonElement x : e.getAsJsonArray()) out.add(convert(x));
            return out;
        }
        Map<String, Object> out = new LinkedHashMap<>();
        for (var en : e.getAsJsonObject().entrySet()) out.put(en.getKey(), convert(en.getValue()));
        return out;
    }

    static JsonElement toJson(Object v) {
        if (v == null) return com.google.gson.JsonNull.INSTANCE;
        if (v instanceof String s) return new JsonPrimitive(s);
        if (v instanceof Double d) return d == Math.rint(d) && Math.abs(d) < 1e15 ? new JsonPrimitive(d.longValue()) : new JsonPrimitive(d);
        if (v instanceof Number n) return new JsonPrimitive(n);
        if (v instanceof Boolean b) return new JsonPrimitive(b);
        if (v instanceof List<?> l) {
            JsonArray a = new JsonArray();
            for (Object o : l) a.add(toJson(o));
            return a;
        }
        if (v instanceof Map<?, ?> m) {
            JsonObject o = new JsonObject();
            for (var e : m.entrySet()) o.add(String.valueOf(e.getKey()), toJson(e.getValue()));
            return o;
        }
        return new JsonPrimitive(String.valueOf(v));
    }

    static String stringify(Object v) {
        return toJson(v).toString();
    }
}
