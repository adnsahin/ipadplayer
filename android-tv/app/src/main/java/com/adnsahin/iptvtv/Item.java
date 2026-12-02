package com.adnsahin.iptvtv;

import org.json.JSONException;
import org.json.JSONObject;

/** Bir kanal, film, dizi ya da dizi bölümü. */
public final class Item {
    public static final int LIVE = 0, VOD = 1, SERIES = 2, EPISODE = 3;

    public int kind;
    public String name = "";
    public String logo = "";
    public String group = "";
    public String url = "";        // oynatma adresi (dizilerde boş)
    public String ext = "";        // film/bölüm dosya uzantısı
    public String seriesId = "";
    public String rating = "";
    public String streamId = "";   // Xtream kimliği (yayın akışı ve film bilgisi için)
    public long added;             // eklenme zamanı (sn) — "Eklenenlere göre" sıralaması
    public int archive;            // geriye dönük izleme (gün); 0 = yok
    public int num;                // sağlayıcının kanal/film numarası
    public String plot = "";       // bölüm konusu (yalnızca bellekte)
    public String duration = "";   // bölüm süresi (yalnızca bellekte)
    public String search = "";     // arama için küçük harfli, Türkçe karakterden arındırılmış ad

    public float ratingValue() {
        try {
            return Float.parseFloat(rating);
        } catch (Exception e) {
            return 0f;
        }
    }

    /** Favori/kaldığı yer anahtarı: dizilerde URL yok, dizi kimliği kullanılır. */
    public String key() {
        return kind == SERIES ? "series:" + seriesId : url;
    }

    public boolean playable() {
        return kind != SERIES;
    }

    public JSONObject toJson() {
        JSONObject o = new JSONObject();
        try {
            o.put("k", kind).put("n", name).put("l", logo).put("g", group)
                    .put("u", url).put("e", ext).put("s", seriesId).put("i", streamId).put("r", rating).put("a", archive);
        } catch (JSONException ignored) {
        }
        return o;
    }

    public static Item fromJson(JSONObject o) {
        Item it = new Item();
        it.kind = o.optInt("k");
        it.name = o.optString("n");
        it.logo = o.optString("l");
        it.group = o.optString("g");
        it.url = o.optString("u");
        it.ext = o.optString("e");
        it.seriesId = o.optString("s");
        it.streamId = o.optString("i");
        it.rating = o.optString("r");
        it.archive = o.optInt("a");
        it.search = fold(it.name);
        return it;
    }

    /** Türkçe karakterlere duyarsız arama için. */
    public static String fold(String s) {
        if (s == null) return "";
        StringBuilder b = new StringBuilder(s.length());
        for (char c : s.toLowerCase(java.util.Locale.ROOT).toCharArray()) {
            switch (c) {
                case 'ı': case 'i': case 'İ': b.append('i'); break;
                case 'ş': b.append('s'); break;
                case 'ğ': b.append('g'); break;
                case 'ü': b.append('u'); break;
                case 'ö': b.append('o'); break;
                case 'ç': b.append('c'); break;
                case '̇': break;
                default: b.append(c);
            }
        }
        return b.toString();
    }
}
