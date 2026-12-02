package com.adnsahin.iptvtv;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Hesaplar, ayarlar, favoriler, son izlenenler ve kaldığı yer bilgisi (cihazda saklanır). */
public final class Store {
    private final SharedPreferences p;
    private final SharedPreferences pos;
    private LinkedHashMap<String, Item> favs;

    public Store(Context c) {
        p = c.getSharedPreferences("iptv", Context.MODE_PRIVATE);
        pos = c.getSharedPreferences("iptv_pos", Context.MODE_PRIVATE);
        migrate();
    }

    // ------------------------------------------------------------------ hesaplar

    public static final class Account {
        public String id = "";
        public String name = "";
        public String type = "xt";   // xt | m3u
        public String server = "", user = "", pass = "", m3u = "";

        public String base() {
            String s = server.trim();
            while (s.endsWith("/")) s = s.substring(0, s.length() - 1);
            return s;
        }

        public String label() {
            if (!name.isEmpty()) return name;
            return "xt".equals(type) ? user + " @ " + base().replaceFirst("^https?://", "") : "M3U listesi";
        }

        public boolean isXtream() {
            return "xt".equals(type);
        }

        JSONObject toJson() throws JSONException {
            return new JSONObject().put("id", id).put("name", name).put("type", type)
                    .put("server", server).put("user", user).put("pass", pass).put("m3u", m3u);
        }

        static Account fromJson(JSONObject o) {
            Account a = new Account();
            a.id = o.optString("id");
            a.name = o.optString("name");
            a.type = o.optString("type", "xt");
            a.server = o.optString("server");
            a.user = o.optString("user");
            a.pass = o.optString("pass");
            a.m3u = o.optString("m3u");
            return a;
        }
    }

    /** İlk sürümdeki tek hesabı yeni çoklu hesap listesine taşır. */
    private void migrate() {
        if (!p.contains("acc_type") || p.contains("accounts")) return;
        Account a = new Account();
        a.id = "a" + System.currentTimeMillis();
        a.type = p.getString("acc_type", "xt");
        a.server = p.getString("acc_server", "");
        a.user = p.getString("acc_user", "");
        a.pass = p.getString("acc_pass", "");
        a.m3u = p.getString("acc_m3u", "");
        List<Account> l = new ArrayList<>();
        l.add(a);
        writeAccounts(l);
        p.edit().putString("active", a.id).remove("acc_type").apply();
    }

    public List<Account> accounts() {
        List<Account> out = new ArrayList<>();
        try {
            JSONArray a = new JSONArray(p.getString("accounts", "[]"));
            for (int i = 0; i < a.length(); i++) out.add(Account.fromJson(a.getJSONObject(i)));
        } catch (JSONException ignored) {
        }
        return out;
    }

    private void writeAccounts(List<Account> l) {
        JSONArray a = new JSONArray();
        try {
            for (Account x : l) a.put(x.toJson());
        } catch (JSONException ignored) {
        }
        p.edit().putString("accounts", a.toString()).apply();
    }

    public Account account(String id) {
        for (Account a : accounts()) if (a.id.equals(id)) return a;
        return null;
    }

    /** Etkin hesap (yoksa ilk hesap, hiç yoksa null). */
    public Account account() {
        List<Account> l = accounts();
        if (l.isEmpty()) return null;
        String id = p.getString("active", "");
        for (Account a : l) if (a.id.equals(id)) return a;
        return l.get(0);
    }

    public void setActive(String id) {
        p.edit().putString("active", id).apply();
    }

    /** Ekler ya da aynı kimlikliyi günceller ve etkin yapar. */
    public void saveAccount(Account acc) {
        if (acc.id.isEmpty()) acc.id = "a" + System.currentTimeMillis();
        List<Account> l = accounts();
        boolean found = false;
        for (int i = 0; i < l.size(); i++) {
            if (l.get(i).id.equals(acc.id)) {
                l.set(i, acc);
                found = true;
            }
        }
        if (!found) l.add(acc);
        writeAccounts(l);
        setActive(acc.id);
    }

    public void deleteAccount(String id) {
        List<Account> l = accounts();
        for (int i = l.size() - 1; i >= 0; i--) if (l.get(i).id.equals(id)) l.remove(i);
        writeAccounts(l);
        if (id.equals(p.getString("active", ""))) p.edit().putString("active", l.isEmpty() ? "" : l.get(0).id).apply();
    }

    // ------------------------------------------------------------------ ayarlar

    public static final String BUFFER = "buffer";        // 0 normal, 1 büyük, 2 çok büyük
    public static final String LIVE_HLS = "live_hls";    // canlıda TS yerine HLS
    public static final String ASPECT = "aspect";        // 0 sığdır, 1 doldur, 2 yakınlaştır
    public static final String DIRECT = "direct_play";   // kanala tıklayınca doğrudan tam ekran

    public static final String LIVE_SORT = "live_sort";  // 0 sağlayıcı sırası, 1 A-Z, 2 Z-A
    public static final String VOD_SORT = "vod_sort";    // 0 numara, 1 eklenme, 2 puan, 3 A-Z, 4 Z-A
    public static final String EXTERNAL = "external";    // filmleri harici oynatıcıda aç
    public static final String SUB_SIZE = "sub_size";    // 0 küçük, 1 normal, 2 büyük
    public static final String SUBS_OFF = "subs_off";    // altyazı kullanıcı tarafından kapatıldı
    public static final String AFR_OFF = "afr_off";      // ekran yenileme hızını yayına eşleme kapalı
    public static final String STATS = "stats";          // oynatıcıda yayın bilgisi göster

    // ---- kategori listeleri: gizli ve kilitli (ebeveyn kontrolü) ----
    private java.util.Set<String> stringSet(String key) {
        java.util.Set<String> out = new java.util.HashSet<>();
        try {
            JSONArray a = new JSONArray(p.getString(key, "[]"));
            for (int i = 0; i < a.length(); i++) out.add(a.getString(i));
        } catch (JSONException ignored) {
        }
        return out;
    }

    private void putStringSet(String key, java.util.Set<String> v) {
        JSONArray a = new JSONArray();
        for (String s : v) a.put(s);
        p.edit().putString(key, a.toString()).apply();
    }

    /** Bölüm başına gizlenen kategoriler (mod: 0 canlı, 1 film, 2 dizi). */
    public java.util.Set<String> hidden(int mode) {
        return stringSet("hidden_" + mode);
    }

    public void setHidden(int mode, java.util.Set<String> cats) {
        putStringSet("hidden_" + mode, cats);
    }

    /** PIN ile kilitlenen kategoriler. */
    public java.util.Set<String> locked(int mode) {
        return stringSet("locked_" + mode);
    }

    public void setLocked(int mode, java.util.Set<String> cats) {
        putStringSet("locked_" + mode, cats);
    }

    public String pin() {
        return p.getString("pin", "0000");
    }

    public void setPin(String pin) {
        p.edit().putString("pin", pin).apply();
    }

    public void clearRecent() {
        p.edit().remove("recent").apply();
    }

    public void clearPositions() {
        pos.edit().clear().apply();
    }

    public int getInt(String k, int def) {
        return p.getInt(k, def);
    }

    public void setInt(String k, int v) {
        p.edit().putInt(k, v).apply();
    }

    public boolean getBool(String k) {
        return p.getBoolean(k, false);
    }

    public void setBool(String k, boolean v) {
        p.edit().putBoolean(k, v).apply();
    }

    // ------------------------------------------------------------------ favoriler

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
        else {
            m.put(it.key(), it);
            added = true;
        }
        JSONArray a = new JSONArray();
        for (Item f : m.values()) a.put(f.toJson());
        p.edit().putString("favs", a.toString()).apply();
        return added;
    }

    public List<Item> favs() {
        return new ArrayList<>(favMap().values());
    }

    // ------------------------------------------------------------------ son izlenen kanallar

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

    public void setLastChannel(String url) {
        p.edit().putString("last_channel", url).apply();
    }

    // ------------------------------------------------------------------ film/bölüm kaldığı yer (ms)

    public long position(String url) {
        return pos.getLong(url, 0);
    }

    public long duration(String url) {
        return pos.getLong("d:" + url, 0);
    }

    public void savePosition(String url, long ms, long durationMs) {
        SharedPreferences.Editor e = pos.edit();
        if (ms <= 0) e.remove(url).remove("d:" + url);
        else {
            e.putLong(url, ms);
            if (durationMs > 0) e.putLong("d:" + url, durationMs);
        }
        Map<String, ?> all = pos.getAll();
        if (all.size() > 600) {   // sınırsız büyümesin
            e.clear().putLong(url, ms);
        }
        e.apply();
    }

    /** İzlemeye devam edilecek içeriklerin adresleri. */
    public java.util.Set<String> inProgress() {
        java.util.Set<String> out = new java.util.HashSet<>();
        for (String k : pos.getAll().keySet()) if (!k.startsWith("d:")) out.add(k);
        return out;
    }
}
