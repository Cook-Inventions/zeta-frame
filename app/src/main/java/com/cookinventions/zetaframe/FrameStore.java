package com.cookinventions.zetaframe;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/** The frames this phone has been paired with (by NFC tap), kept in app-private storage. */
final class FrameStore {

    static final class Frame {
        String name, mac;
        int type;
    }

    final List<Frame> frames = new ArrayList<>();
    private String selectedMac;
    private final SharedPreferences prefs;

    FrameStore(Context c) {
        prefs = c.getSharedPreferences("zetaframe", Context.MODE_PRIVATE);
        try {
            JSONArray a = new JSONArray(prefs.getString("frames", "[]"));
            for (int i = 0; i < a.length(); i++) {
                JSONObject o = a.getJSONObject(i);
                Frame f = new Frame();
                f.name = o.getString("name"); f.mac = o.getString("mac"); f.type = o.optInt("type", 6);
                frames.add(f);
            }
        } catch (Exception ignore) {}
        selectedMac = prefs.getString("selected", null);
    }

    void save() {
        JSONArray a = new JSONArray();
        try {
            for (Frame f : frames)
                a.put(new JSONObject().put("name", f.name).put("mac", f.mac).put("type", f.type));
        } catch (Exception ignore) {}
        prefs.edit().putString("frames", a.toString()).putString("selected", selectedMac).apply();
    }

    Frame find(String mac) {
        for (Frame f : frames) if (f.mac.equalsIgnoreCase(mac)) return f;
        return null;
    }

    Frame selected() {
        Frame f = selectedMac == null ? null : find(selectedMac);
        return f != null ? f : (frames.isEmpty() ? null : frames.get(0));
    }
    int selectedIndex() { return frames.indexOf(selected()); }

    void select(Frame f) { selectedMac = f.mac; save(); }

    Frame add(String name, String mac, int type) {
        Frame f = find(mac);
        if (f == null) { f = new Frame(); f.mac = mac; frames.add(f); }
        f.name = name; f.type = type;
        select(f);
        return f;
    }

    void remove(Frame f) {
        frames.remove(f);
        if (f.mac.equalsIgnoreCase(selectedMac)) selectedMac = null;
        save();
    }
}
