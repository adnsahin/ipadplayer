package com.adnsahin.iptvtv;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONException;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Hesap, favoriler, son izlenenler ve kaldığı yer bilgisi (cihazda saklanır). */
public final class Store {
    private final SharedPreferences p;
    private final SharedPreferences pos;
    private LinkedHashMap<String, Item> favs;

    public Store(Context c) {
        p = c.getSharedPreferences("iptv", Context.MODE_PRIVATE);
        pos = c.getSharedPreferences("iptv_pos", Context.MODE_PRIVATE);
    }

    // ---- hesap ----
    public static final class Account {
        public String type = "xt";   // xt | m3u
        public String server = "", user = "", pass = "", m3u = "";

        public String base() {
            String s = server.trim();
            while (s.endsWith("/")) s = s.substring(0, s.length() - 1);
            return s;
        }

        public String label() {
            return "xt".equals(type) ? user + " @ " + base().replaceFirst("^https?://", "") : "M3U listesi";
        }
    }

    public Account account() {
        if (!p.contains("acc_type")) return null;
        Account a = new Account();
        a.type = p.getString("acc_type", "xt");
        a.server = p.getString("acc_server", "");
        a.user = p.getString("acc_user", "");
        a.pass = p.getString("acc_pass", "");
        a.m3u = p.getString("acc_m3u", "");
        return a;
    }

    public void saveAccount(Account a) {
        p.edit().putString("acc_type", a.type).putString("acc_server", a.server)
                .putString("acc_user", a.user).putString("acc_pass", a.pass)
                .putString("acc_m3u", a.m3u).apply();
    }

    // ---- favoriler (tüm bilgileriyle saklanır; listeyi yeniden indirmeden gösterilir) ----
    private LinkedHashMap<String, Item> favMap() {
        if (favs == null) {
            favs = new LinkedHashMap<>();
            try {
                JSONArray a = new JSONArray(p.getString("favs", "[]"));
                for (int i = 0; i < a.length(); i++) {
                    Item it = Item.fromJson(a.getJSONObject(i));
                    favs.put(it.key(), it);
                }
            } catch (JSONException ignored) {
            }
        }
        return favs;
    }

    public boolean isFav(Item it) {
        return favMap().containsKey(it.key());
    }

    /** @return yeni durum (true = favoriye eklendi) */
    public boolean toggleFav(Item it) {
        LinkedHashMap<String, Item> m = favMap();
        boolean added;
        if (m.remove(it.key()) != null) added = false;
        else { m.put(it.key(), it); added = true; }
        JSONArray a = new JSONArray();
        for (Item f : m.values()) a.put(f.toJson());
        p.edit().putString("favs", a.toString()).apply();
        return added;
    }

    public List<Item> favs() {
        return new ArrayList<>(favMap().values());
    }

    // ---- son izlenen kanallar ----
    public List<String> recent() {
        List<String> out = new ArrayList<>();
        try {
            JSONArray a = new JSONArray(p.getString("recent", "[]"));
            for (int i = 0; i < a.length(); i++) out.add(a.getString(i));
        } catch (JSONException ignored) {
        }
        return out;
    }

    public void addRecent(String url) {
        List<String> r = recent();
        r.remove(url);
        r.add(0, url);
        JSONArray a = new JSONArray();
        for (int i = 0; i < r.size() && i < 30; i++) a.put(r.get(i));
        p.edit().putString("recent", a.toString()).apply();
    }

    public String lastChannel() {
        return p.getString("last_channel", "");
    }

    public void setLastChannel(String url) {
        p.edit().putString("last_channel", url).apply();
    }

    // ---- film/bölüm kaldığı yer (ms) ----
    public long position(String url) {
        return pos.getLong(url, 0);
    }

    public void savePosition(String url, long ms) {
        SharedPreferences.Editor e = pos.edit();
        if (ms <= 0) e.remove(url); else e.putLong(url, ms);
        Map<String, ?> all = pos.getAll();
        if (all.size() > 300) e.clear().putLong(url, ms);   // sınırsız büyümesin
        e.apply();
    }
}
