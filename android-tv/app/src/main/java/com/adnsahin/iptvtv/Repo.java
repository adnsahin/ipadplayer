package com.adnsahin.iptvtv;

import android.content.Context;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Xtream API ve M3U listelerinden içerik yükler; yanıtları diske önbelleğe alır. */
public final class Repo {
    public static final String UA = "VLC/3.0.20 LibVLC/3.0.20";
    private static final long CACHE_MS = 6 * 60 * 60 * 1000L;   // 6 saat

    public interface Cb<T> {
        void ok(T value);
        void fail(String message);
    }

    /** Bir bölümün (Canlı/Filmler/Diziler) kategorileri ve içerikleri. */
    public static final class Catalog {
        public final List<String> cats = new ArrayList<>();
        public final Map<String, List<Item>> byCat = new LinkedHashMap<>();
        public final List<Item> all = new ArrayList<>();

        void add(Item it) {
            List<Item> l = byCat.get(it.group);
            if (l == null) {
                l = new ArrayList<>();
                byCat.put(it.group, l);
                if (!cats.contains(it.group)) cats.add(it.group);
            }
            l.add(it);
            all.add(it);
        }

        /** Boş kategorileri at, sırayı API'deki gibi koru. */
        void tidy() {
            Iterator<String> i = cats.iterator();
            while (i.hasNext()) if (!byCat.containsKey(i.next())) i.remove();
        }
    }

    private static final ExecutorService IO = Executors.newFixedThreadPool(3);
    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    private final Context ctx;
    private final Store.Account acc;

    public Repo(Context ctx, Store.Account acc) {
        this.ctx = ctx.getApplicationContext();
        this.acc = acc;
    }

    // ------------------------------------------------------------------ HTTP

    public static String get(String url) throws Exception {
        for (int hop = 0; hop < 5; hop++) {   // http<->https yönlendirmelerini de izle
            HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
            c.setConnectTimeout(15000);
            c.setReadTimeout(60000);
            c.setInstanceFollowRedirects(false);
            c.setRequestProperty("User-Agent", UA);
            int code = c.getResponseCode();
            if (code >= 300 && code < 400 && c.getHeaderField("Location") != null) {
                url = new URL(new URL(url), c.getHeaderField("Location")).toString();
                c.disconnect();
                continue;
            }
            if (code != 200) {
                c.disconnect();
                throw new Exception("Sunucu hata döndü (" + code + ")");
            }
            try (InputStream in = c.getInputStream()) {
                return new String(readAll(in), StandardCharsets.UTF_8);
            } finally {
                c.disconnect();
            }
        }
        throw new Exception("Çok fazla yönlendirme");
    }

    private static byte[] readAll(InputStream in) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[32768];
        int n;
        while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
        return out.toByteArray();
    }

    private <T> void run(Task<T> t, Cb<T> cb) {
        IO.execute(() -> {
            try {
                T v = t.call();
                MAIN.post(() -> cb.ok(v));
            } catch (Exception e) {
                String m = e.getMessage() != null ? e.getMessage() : e.toString();
                if (e instanceof java.net.UnknownHostException) m = "Sunucu bulunamadı. İnternet bağlantısını kontrol edin.";
                if (e instanceof java.net.SocketTimeoutException) m = "Sunucu yanıt vermedi (zaman aşımı).";
                final String msg = m;
                MAIN.post(() -> cb.fail(msg));
            }
        });
    }

    private interface Task<T> {
        T call() throws Exception;
    }

    // ------------------------------------------------------------------ önbellek

    private File cacheFile(String name) {
        return new File(ctx.getFilesDir(), "cache_" + acc.id + "_" + name + ".json");
    }

    private String cached(String name, boolean allowOld) {
        File f = cacheFile(name);
        if (!f.exists() || (!allowOld && System.currentTimeMillis() - f.lastModified() > CACHE_MS)) return null;
        try (FileInputStream in = new FileInputStream(f)) {
            return new String(readAll(in), StandardCharsets.UTF_8);
        } catch (Exception e) {
            return null;
        }
    }

    private void writeCache(String name, String text) {
        try (FileOutputStream out = new FileOutputStream(cacheFile(name))) {
            out.write(text.getBytes(StandardCharsets.UTF_8));
        } catch (Exception ignored) {
        }
    }

    public void clearCache() {
        File[] fs = ctx.getFilesDir().listFiles();
        if (fs != null) for (File f : fs) if (f.getName().startsWith("cache_" + acc.id + "_")) f.delete();
    }

    /** Önce taze önbellek, yoksa ağ; ağ hata verirse eski önbellek. */
    private String fetchCached(String name, String url, boolean refresh) throws Exception {
        if (!refresh) {
            String c = cached(name, false);
            if (c != null) return c;
        }
        try {
            String t = get(url);
            writeCache(name, t);
            return t;
        } catch (Exception e) {
            String old = cached(name, true);
            if (old != null) return old;
            throw e;
        }
    }

    // ------------------------------------------------------------------ Xtream

    private String api(String action) {
        return acc.base() + "/player_api.php?username=" + Uri.encode(acc.user) + "&password=" + Uri.encode(acc.pass)
                + (action == null ? "" : "&action=" + action);
    }

    private String path(String kind) {
        return acc.base() + "/" + kind + "/" + Uri.encode(acc.user) + "/" + Uri.encode(acc.pass) + "/";
    }

    /** Hesabı doğrular; geçerliyse bitiş tarihini döner. */
    public void login(Cb<String> cb) {
        run(() -> {
            JSONObject o = new JSONObject(get(api(null)));
            JSONObject u = o.optJSONObject("user_info");
            if (u == null || u.optInt("auth") != 1) throw new Exception("Kullanıcı adı veya şifre hatalı.");
            String st = u.optString("status", "Active");
            if (!"Active".equalsIgnoreCase(st)) throw new Exception("Hesap durumu: " + st);
            long exp = u.optLong("exp_date", 0);
            return exp > 0 ? "Bitiş: " + android.text.format.DateFormat.format("dd.MM.yyyy", exp * 1000) : "Süresiz";
        }, cb);
    }

    /** Hesap bilgisi (bitiş tarihi, bağlantı sayısı, durum). */
    public void userInfo(Cb<JSONObject> cb) {
        run(() -> {
            JSONObject o = new JSONObject(get(api(null)));
            JSONObject u = o.optJSONObject("user_info");
            if (u == null || u.optInt("auth") != 1) throw new Exception("Hesap doğrulanamadı.");
            return u;
        }, cb);
    }

    /** Geriye dönük izleme (catch-up) adresi: sunucu saatine göre başlangıç ve dakika cinsinden süre. */
    public String timeshiftUrl(Item ch, Prog p) {
        long minutes = Math.max(1, (p.end - p.start) / 60000);
        String start = p.startRaw.isEmpty()
                ? android.text.format.DateFormat.format("yyyy-MM-dd:HH-mm", p.start).toString()
                : p.startRaw.replace(' ', ':').substring(0, Math.min(16, p.startRaw.length())).replaceAll("(\\d{2}):(\\d{2})$", "$1-$2");
        return acc.base() + "/timeshift/" + Uri.encode(acc.user) + "/" + Uri.encode(acc.pass) + "/" + minutes + "/" + start + "/" + ch.streamId + ".ts";
    }

    public void catalog(int mode, boolean refresh, Cb<Catalog> cb) {
        run(() -> "m3u".equals(acc.type) ? m3uCatalog(mode, refresh) : xtCatalog(mode, refresh), cb);
    }

    private Catalog xtCatalog(int mode, boolean refresh) throws Exception {
        String k = mode == Item.LIVE ? "live" : mode == Item.VOD ? "vod" : "series";
        JSONArray cats = new JSONArray(fetchCached(k + "_cats", api("get_" + k + "_categories"), refresh));
        String act = mode == Item.LIVE ? "get_live_streams" : mode == Item.VOD ? "get_vod_streams" : "get_series";
        JSONArray arr = new JSONArray(fetchCached(k + "_items", api(act), refresh));

        Catalog c = new Catalog();
        Map<String, String> names = new LinkedHashMap<>();
        for (int i = 0; i < cats.length(); i++) {
            JSONObject o = cats.getJSONObject(i);
            names.put(o.optString("category_id"), o.optString("category_name"));
            c.cats.add(o.optString("category_name"));
        }
        String livePath = path("live"), moviePath = path("movie");
        for (int i = 0; i < arr.length(); i++) {
            JSONObject s = arr.getJSONObject(i);
            Item it = new Item();
            it.kind = mode;
            it.name = s.optString("name", "Adsız").trim();
            String g = names.get(s.optString("category_id"));
            it.group = g != null ? g : "Diğer";
            it.rating = s.optString("rating", "");
            if (it.rating.isEmpty() || "null".equals(it.rating)) it.rating = "";
            it.streamId = s.optString("stream_id");
            it.added = s.optLong("added", s.optLong("last_modified", 0));
            it.num = s.optInt("num", i + 1);
            if (s.optInt("tv_archive", 0) == 1) it.archive = Math.max(1, s.optInt("tv_archive_duration", 1));
            if (mode == Item.LIVE) {
                it.logo = s.optString("stream_icon");
                it.url = livePath + s.optString("stream_id") + ".ts";   // Android'de TS daha akıcı
            } else if (mode == Item.VOD) {
                it.logo = s.optString("stream_icon");
                it.ext = s.optString("container_extension", "mp4").toLowerCase();
                it.url = moviePath + s.optString("stream_id") + "." + it.ext;
            } else {
                it.logo = s.optString("cover");
                it.seriesId = s.optString("series_id");
            }
            it.search = Item.fold(it.name);
            c.add(it);
        }
        c.tidy();
        return c;
    }

    public void episodes(Item show, Cb<Catalog> cb) {
        run(() -> {
            JSONObject o = new JSONObject(get(api("get_series_info&series_id=" + Uri.encode(show.seriesId))));
            Object eps = o.opt("episodes");
            List<String> seasons = new ArrayList<>();
            Map<String, JSONArray> bySeason = new LinkedHashMap<>();
            if (eps instanceof JSONObject) {
                Iterator<String> keys = ((JSONObject) eps).keys();
                while (keys.hasNext()) {
                    String key = keys.next();
                    seasons.add(key);
                    bySeason.put(key, ((JSONObject) eps).getJSONArray(key));
                }
            } else if (eps instanceof JSONArray) {   // bazı paneller dizi döndürür
                JSONArray a = (JSONArray) eps;
                for (int i = 0; i < a.length(); i++) {
                    seasons.add(String.valueOf(i + 1));
                    bySeason.put(String.valueOf(i + 1), a.getJSONArray(i));
                }
            }
            java.util.Collections.sort(seasons, (x, y) -> {
                try { return Integer.parseInt(x) - Integer.parseInt(y); } catch (Exception e) { return x.compareTo(y); }
            });
            Catalog c = new Catalog();
            String pre = path("series");
            for (String s : seasons) {
                JSONArray list = bySeason.get(s);
                for (int i = 0; i < list.length(); i++) {
                    JSONObject e = list.getJSONObject(i);
                    Item it = new Item();
                    it.kind = Item.EPISODE;
                    it.ext = e.optString("container_extension", "mp4").toLowerCase();
                    it.url = pre + e.optString("id") + "." + it.ext;
                    it.name = e.optString("title", show.name + " " + (i + 1) + ". bölüm");
                    JSONObject info = e.optJSONObject("info");
                    it.logo = info != null && info.optString("movie_image").length() > 0 ? info.optString("movie_image") : show.logo;
                    if (info != null) {
                        it.plot = clean(info.optString("plot"));
                        it.duration = clean(info.optString("duration"));
                    }
                    it.num = e.optInt("episode_num", i + 1);
                    it.group = "Sezon " + s;
                    it.search = Item.fold(it.name);
                    c.add(it);
                }
            }
            if (c.all.isEmpty()) throw new Exception("Bu dizide bölüm bulunamadı.");
            return c;
        }, cb);
    }

    // ------------------------------------------------------------------ yayın akışı (EPG)

    public static final class Prog {
        public String title = "", desc = "", startRaw = "";
        public long start, end;   // ms
        public boolean archived;  // sunucuda kaydı var (geriye dönük izlenebilir)

        public boolean isPast() {
            return end <= System.currentTimeMillis();
        }

        public boolean isNow() {
            long t = System.currentTimeMillis();
            return start <= t && t < end;
        }

        public int progress() {
            long t = System.currentTimeMillis();
            if (end <= start) return 0;
            return (int) Math.max(0, Math.min(100, (t - start) * 100 / (end - start)));
        }

        public String time() {
            return android.text.format.DateFormat.format("HH:mm", start) + " – " + android.text.format.DateFormat.format("HH:mm", end);
        }
    }

    private static final Map<String, Object[]> EPG_CACHE = new java.util.HashMap<>();   // streamId -> {zaman, liste}

    private static String b64(String s) {
        if (s == null) return "";
        try {
            return new String(android.util.Base64.decode(s, android.util.Base64.DEFAULT), StandardCharsets.UTF_8).trim();
        } catch (Exception e) {
            return s;
        }
    }

    private static List<Prog> parseEpg(String json) throws Exception {
        JSONObject o = new JSONObject(json);
        JSONArray a = o.optJSONArray("epg_listings");
        List<Prog> out = new ArrayList<>();
        if (a == null) return out;
        for (int i = 0; i < a.length(); i++) {
            JSONObject e = a.getJSONObject(i);
            Prog p = new Prog();
            p.title = b64(e.optString("title"));
            p.desc = b64(e.optString("description"));
            p.start = e.optLong("start_timestamp") * 1000;
            p.end = e.optLong("stop_timestamp", e.optLong("end_timestamp")) * 1000;
            p.startRaw = e.optString("start", "");
            p.archived = e.optInt("has_archive", 0) == 1;
            if (p.start > 0 && p.end > p.start) out.add(p);
        }
        java.util.Collections.sort(out, (x, y) -> Long.compare(x.start, y.start));
        return out;
    }

    /** Şu anki ve sıradaki programlar (5 dk bellekte tutulur). */
    public void shortEpg(Item ch, Cb<List<Prog>> cb) {
        if (!acc.isXtream() || ch.streamId.isEmpty()) {
            cb.ok(new ArrayList<>());
            return;
        }
        Object[] hit = EPG_CACHE.get(ch.streamId);
        if (hit != null && System.currentTimeMillis() - (Long) hit[0] < 5 * 60 * 1000) {
            @SuppressWarnings("unchecked") List<Prog> l = (List<Prog>) hit[1];
            cb.ok(l);
            return;
        }
        run(() -> {
            List<Prog> all = parseEpg(get(api("get_short_epg&stream_id=" + ch.streamId + "&limit=6")));
            List<Prog> out = new ArrayList<>();
            long t = System.currentTimeMillis();
            for (Prog p : all) if (p.end > t) out.add(p);
            EPG_CACHE.put(ch.streamId, new Object[]{System.currentTimeMillis(), out});
            return out;
        }, cb);
    }

    /** Günün tam yayın akışı. */
    public void dayEpg(Item ch, Cb<List<Prog>> cb) {
        if (!acc.isXtream() || ch.streamId.isEmpty()) {
            cb.fail("Bu liste için yayın akışı yok.");
            return;
        }
        run(() -> {
            List<Prog> all = parseEpg(get(api("get_simple_data_table&stream_id=" + ch.streamId)));
            List<Prog> out = new ArrayList<>();
            long t = System.currentTimeMillis();
            long back = ch.archive > 0 ? ch.archive * 24 * 3600 * 1000L : 3 * 3600 * 1000L;   // arşivli kanalda geçmiş günler de
            for (Prog p : all) if (p.end > t - back && p.start < t + 24 * 3600 * 1000L) out.add(p);
            if (out.isEmpty()) throw new Exception("Bu kanal için yayın akışı bilgisi yok.");
            return out;
        }, cb);
    }

    // ------------------------------------------------------------------ dizi bilgisi

    public void seriesInfo(Item show, Cb<VodInfo> cb) {
        run(() -> {
            VodInfo v = new VodInfo();
            JSONObject o = new JSONObject(get(api("get_series_info&series_id=" + Uri.encode(show.seriesId))));
            JSONObject i = o.optJSONObject("info");
            if (i == null) return v;
            v.plot = clean(i.optString("plot"));
            v.genre = clean(i.optString("genre"));
            String rd = clean(i.optString("releaseDate", i.optString("release_date")));
            v.year = rd.length() >= 4 ? rd.substring(0, 4) : "";
            v.cast = clean(i.optString("cast"));
            v.director = clean(i.optString("director"));
            v.rating = clean(i.optString("rating"));
            JSONArray bd = i.optJSONArray("backdrop_path");
            if (bd != null && bd.length() > 0) v.backdrop = bd.optString(0);
            return v;
        }, cb);
    }

    // ------------------------------------------------------------------ film bilgisi

    public static final class VodInfo {
        public String plot = "", genre = "", year = "", duration = "", cast = "", director = "", backdrop = "", rating = "";
    }

    public void vodInfo(Item it, Cb<VodInfo> cb) {
        run(() -> {
            VodInfo v = new VodInfo();
            if (!acc.isXtream() || it.streamId.isEmpty()) return v;
            JSONObject o = new JSONObject(get(api("get_vod_info&vod_id=" + it.streamId)));
            JSONObject i = o.optJSONObject("info");
            if (i == null) return v;
            v.plot = clean(i.optString("plot", i.optString("description")));
            v.genre = clean(i.optString("genre"));
            String rd = clean(i.optString("releasedate", i.optString("release_date")));
            v.year = rd.length() >= 4 ? rd.substring(0, 4) : clean(i.optString("year"));
            v.duration = clean(i.optString("duration"));
            v.cast = clean(i.optString("cast", i.optString("actors")));
            v.director = clean(i.optString("director"));
            v.rating = clean(i.optString("rating"));
            JSONArray bd = i.optJSONArray("backdrop_path");
            if (bd != null && bd.length() > 0) v.backdrop = bd.optString(0);
            return v;
        }, cb);
    }

    private static String clean(String s) {
        return s == null || "null".equals(s) ? "" : s.trim();
    }

    // ------------------------------------------------------------------ düz M3U

    private static final Pattern ATTR = Pattern.compile("([\\w-]+)=\"([^\"]*)\"");

    private Catalog m3uCatalog(int mode, boolean refresh) throws Exception {
        String text = fetchCached("m3u", acc.m3u, refresh);
        if (!text.contains("#EXT")) throw new Exception("Bu bir M3U listesi gibi görünmüyor.");
        Catalog c = new Catalog();
        String name = null, logo = "", group = "";
        for (String raw : text.split("\r?\n")) {
            String l = raw.trim();
            if (l.isEmpty()) continue;
            if (l.startsWith("#EXTINF")) {
                Matcher m = ATTR.matcher(l);
                logo = ""; group = "";
                while (m.find()) {
                    if ("tvg-logo".equals(m.group(1))) logo = m.group(2);
                    if ("group-title".equals(m.group(1))) group = m.group(2);
                }
                int q = l.lastIndexOf("\",");
                name = (q >= 0 ? l.substring(q + 2) : l.substring(l.indexOf(',') + 1)).trim();
            } else if (!l.startsWith("#")) {
                // m3u_plus listelerinde film/dizi adresleri ayırt edilir
                int kind = l.contains("/movie/") ? Item.VOD : l.contains("/series/") ? Item.EPISODE : Item.LIVE;
                boolean want = mode == Item.LIVE ? kind == Item.LIVE : mode == Item.VOD ? kind == Item.VOD : kind == Item.EPISODE;
                if (want) {
                    Item it = new Item();
                    it.kind = kind;
                    it.name = name != null && !name.isEmpty() ? name : l.substring(l.lastIndexOf('/') + 1);
                    it.logo = logo;
                    it.group = group.isEmpty() ? "Diğer" : group;
                    it.url = l;
                    int dot = l.lastIndexOf('.');
                    if (kind != Item.LIVE && dot > l.lastIndexOf('/')) it.ext = l.substring(dot + 1).toLowerCase();
                    it.search = Item.fold(it.name);
                    c.add(it);
                }
                name = null;
            }
        }
        return c;
    }

    /** get.php?username=..&password=.. adresi aslında Xtream hesabıdır. */
    public static Store.Account fromM3uUrl(String url) {
        Uri u = Uri.parse(url.trim());
        if (u.getPath() == null || !u.getPath().endsWith("get.php") || u.getQueryParameter("username") == null) return null;
        Store.Account a = new Store.Account();
        a.type = "xt";
        a.server = u.getScheme() + "://" + u.getEncodedAuthority();
        a.user = u.getQueryParameter("username");
        a.pass = u.getQueryParameter("password") != null ? u.getQueryParameter("password") : "";
        return a;
    }
}
