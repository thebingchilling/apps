package app.wifimac.core;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** The list of networks the module acts on. Immutable; an empty list means "do nothing". */
public final class Config {
    public static final int VERSION = 1;
    public static final int MAX_RULES = 200;

    public static final Config EMPTY = new Config(Collections.emptyList());

    private final List<Rule> rules;
    private final Map<String, Rule> byKey;

    public Config(List<Rule> rules) {
        Map<String, Rule> map = new LinkedHashMap<>();
        for (Rule r : rules) {
            if (r != null && r.problem() == null && map.size() < MAX_RULES) map.put(r.key, r);
        }
        this.byKey = Collections.unmodifiableMap(map);
        this.rules = Collections.unmodifiableList(new ArrayList<>(map.values()));
    }

    public List<Rule> rules() {
        return rules;
    }

    public Rule find(String key) {
        return key == null ? null : byKey.get(key);
    }

    public boolean isEmpty() {
        return rules.isEmpty();
    }

    /** Returns a copy with this rule added, or replacing the one with the same key. */
    public Config with(Rule rule) {
        List<Rule> list = new ArrayList<>();
        boolean replaced = false;
        for (Rule r : rules) {
            if (r.key.equals(rule.key)) {
                list.add(rule);
                replaced = true;
            } else {
                list.add(r);
            }
        }
        if (!replaced) list.add(rule);
        return new Config(list);
    }

    public Config without(String key) {
        List<Rule> list = new ArrayList<>();
        for (Rule r : rules) if (!r.key.equals(key)) list.add(r);
        return new Config(list);
    }

    public String toJson() {
        try {
            JSONArray arr = new JSONArray();
            for (Rule r : rules) arr.put(r.toJson());
            JSONObject o = new JSONObject();
            o.put("v", VERSION);
            o.put("networks", arr);
            return o.toString();
        } catch (JSONException e) {
            throw new IllegalStateException(e);
        }
    }

    /**
     * Parses a stored config. Never throws: anything unreadable gives EMPTY, and single bad
     * entries are skipped, so a damaged config can only ever make the module do less.
     */
    public static Config parse(String json) {
        if (json == null || json.isEmpty() || json.length() > 256 * 1024) return EMPTY;
        try {
            JSONObject o = new JSONObject(json);
            if (o.optInt("v", -1) != VERSION) return EMPTY;
            JSONArray arr = o.optJSONArray("networks");
            if (arr == null) return EMPTY;
            List<Rule> list = new ArrayList<>();
            for (int i = 0; i < arr.length() && i < MAX_RULES; i++) {
                Rule r = Rule.fromJson(arr.optJSONObject(i));
                if (r != null) list.add(r);
            }
            return new Config(list);
        } catch (JSONException | RuntimeException e) {
            return EMPTY;
        }
    }
}
