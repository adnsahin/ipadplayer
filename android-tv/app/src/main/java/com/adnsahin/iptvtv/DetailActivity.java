package com.adnsahin.iptvtv;

import android.app.Activity;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.style.ForegroundColorSpan;
import android.view.View;
import android.widget.TextView;
import android.widget.Toast;

/**
 * Film ya da dizi detayı: üstte arka plan görseli, solda afiş; Başlat / Sezon izle, favori,
 * yıl, tür, 5 yıldızlı puan, süre, eklenme tarihi, konu, oyuncular.
 */
public class DetailActivity extends Activity {
    private Store store;
    private Item item;
    private boolean series;
    private TextView btnPlay, btnRestart, btnFav;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        if (Session.list == null || Session.index >= Session.list.size()) {
            finish();
            return;
        }
        setContentView(R.layout.activity_detail);
        store = new Store(this);
        item = Session.list.get(Session.index);
        series = item.kind == Item.SERIES;

        ((TextView) findViewById(R.id.dTitle)).setText(item.name);
        setMeta(null);
        Images.load(findViewById(R.id.poster), item.logo, 300);
        Images.load(findViewById(R.id.backdrop), item.logo, 480);
        btnPlay = findViewById(R.id.btnPlay);
        btnRestart = findViewById(R.id.btnRestart);
        btnFav = findViewById(R.id.btnFav);

        btnPlay.setOnClickListener(v -> play());
        btnRestart.setOnClickListener(v -> {
            store.savePosition(item.url, 0, 0);
            play();
        });
        btnFav.setOnClickListener(v -> {
            boolean added = store.toggleFav(item);
            Toast.makeText(this, added ? "★ Favorilere eklendi" : "Favorilerden çıkarıldı", Toast.LENGTH_SHORT).show();
            refreshButtons();
        });
        ((TextView) findViewById(R.id.dWarn)).setText(item.ext.isEmpty() ? "" : "Dosya biçimi: " + item.ext.toUpperCase());

        Store.Account acc = store.account();
        if (acc != null) {
            Repo repo = new Repo(this, acc);
            Repo.Cb<Repo.VodInfo> cb = new Repo.Cb<Repo.VodInfo>() {
                @Override
                public void ok(Repo.VodInfo v) {
                    setMeta(v);
                    ((TextView) findViewById(R.id.dPlot)).setText(v.plot.isEmpty() ? "Konu bilgisi yok." : v.plot);
                    TextView castTop = findViewById(R.id.dCastTop), cast = findViewById(R.id.dCast);
                    if (series) {   // dizide oyuncular başlığın altında
                        castTop.setText(v.cast.isEmpty() ? "" : "Oyuncular:  " + v.cast);
                        castTop.setVisibility(v.cast.isEmpty() ? View.GONE : View.VISIBLE);
                        cast.setText(v.director.isEmpty() ? "" : "Yönetmen: " + v.director);
                    } else {
                        StringBuilder c = new StringBuilder();
                        if (!v.director.isEmpty()) c.append("Yönetmen: ").append(v.director);
                        if (!v.cast.isEmpty()) c.append(c.length() > 0 ? "\n" : "").append("Oyuncular: ").append(v.cast);
                        cast.setText(c);
                    }
                    if (!v.backdrop.isEmpty()) Images.load(findViewById(R.id.backdrop), v.backdrop, 960);
                }

                @Override
                public void fail(String m) {
                    ((TextView) findViewById(R.id.dPlot)).setText("Bilgi alınamadı: " + m);
                }
            };
            if (series) repo.seriesInfo(item, cb);
            else repo.vodInfo(item, cb);
        }
        btnPlay.requestFocus();
    }

    /** "2014   Dram / Aksiyon", 5 yıldız + puan + süre, eklenme tarihi. */
    private void setMeta(Repo.VodInfo v) {
        String year = v != null ? v.year : "";
        ((TextView) findViewById(R.id.dTitle)).setText(item.name + (year.isEmpty() || item.name.contains(year) ? "" : " - " + year));
        ((TextView) findViewById(R.id.dMeta)).setText((year.isEmpty() ? "" : year + "     ") + (v != null ? v.genre.replace(",", " /") : item.group));

        float r;
        try {
            r = Float.parseFloat(v != null && !v.rating.isEmpty() ? v.rating : item.rating);
        } catch (Exception e) {
            r = 0;
        }
        int stars = Math.round(r / 2f);
        SpannableStringBuilder s = new SpannableStringBuilder();
        for (int i = 0; i < 5; i++) {
            int st = s.length();
            s.append("★ ");
            int color = getResources().getColor(i < stars ? R.color.gold : R.color.muted);
            s.setSpan(new ForegroundColorSpan(i < stars ? color : 0x66FFFFFF), st, st + 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
        if (r > 0) s.append("  ").append(String.format(java.util.Locale.ROOT, "%.1f", r / 2f));
        if (v != null && !v.duration.isEmpty()) s.append("      ").append(v.duration);
        ((TextView) findViewById(R.id.dRating)).setText(s);
        ((TextView) findViewById(R.id.dAdded)).setText(item.added > 0
                ? "Ekleme tarihi:  " + android.text.format.DateFormat.format("yyyy-MM-dd", item.added * 1000) : "");
    }

    private void refreshButtons() {
        if (series) {
            btnPlay.setText("▶  Sezon izle");
            btnRestart.setVisibility(View.GONE);
        } else {
            long pos = store.position(item.url);
            if (pos > 30000) {
                btnPlay.setText("▶  Devam et (" + fmt(pos) + ")");
                btnRestart.setVisibility(View.VISIBLE);
            } else {
                btnPlay.setText("▶  Başlat");
                btnRestart.setVisibility(View.GONE);
            }
        }
        btnFav.setText(store.isFav(item) ? "★" : "☆");
        btnFav.setTextColor(getResources().getColor(store.isFav(item) ? R.color.gold : R.color.text));
    }

    private static String fmt(long ms) {
        long s = ms / 1000;
        return s >= 3600 ? String.format(java.util.Locale.ROOT, "%d:%02d:%02d", s / 3600, s / 60 % 60, s % 60)
                : String.format(java.util.Locale.ROOT, "%d:%02d", s / 60, s % 60);
    }

    private void play() {
        if (series) {
            Session.show = item;
            startActivity(new Intent(this, EpisodesActivity.class));
            return;
        }
        if (store.getBool(Store.EXTERNAL)) {   // ayarlardan: harici oynatıcı (VLC, MX vb.)
            Intent i = new Intent(Intent.ACTION_VIEW).setDataAndType(Uri.parse(item.url), "video/*");
            try {
                startActivity(Intent.createChooser(i, "Oynatıcı seçin"));
                return;
            } catch (Exception e) {
                Toast.makeText(this, "Harici oynatıcı bulunamadı, uygulama içinde açılıyor", Toast.LENGTH_SHORT).show();
            }
        }
        startActivity(new Intent(this, PlayerActivity.class));
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (item != null) refreshButtons();
    }
}
