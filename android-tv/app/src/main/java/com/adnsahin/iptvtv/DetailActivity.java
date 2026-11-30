package com.adnsahin.iptvtv;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.view.View;
import android.widget.ImageView;
import android.widget.TextView;

/** Film detayı: afiş, konu, oyuncular; İzle / Devam et / Baştan başla / Favori. */
public class DetailActivity extends Activity {
    private Store store;
    private Item item;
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

        ((TextView) findViewById(R.id.dTitle)).setText(item.name);
        TextView meta = findViewById(R.id.dMeta);
        meta.setText(metaLine(null));
        Images.load(findViewById(R.id.poster), item.logo, 460);
        btnPlay = findViewById(R.id.btnPlay);
        btnRestart = findViewById(R.id.btnRestart);
        btnFav = findViewById(R.id.btnFav);

        btnPlay.setOnClickListener(v -> play());
        btnRestart.setOnClickListener(v -> {
            store.savePosition(item.url, 0, 0);
            play();
        });
        btnFav.setOnClickListener(v -> {
            store.toggleFav(item);
            refreshButtons();
        });

        TextView warn = findViewById(R.id.dWarn);
        warn.setText(item.ext.isEmpty() ? "" : "Dosya biçimi: " + item.ext.toUpperCase());

        Store.Account acc = store.account();
        if (acc != null) {
            new Repo(this, acc).vodInfo(item, new Repo.Cb<Repo.VodInfo>() {
                @Override
                public void ok(Repo.VodInfo v) {
                    meta.setText(metaLine(v));
                    ((TextView) findViewById(R.id.dPlot)).setText(v.plot.isEmpty() ? "Konu bilgisi yok." : v.plot);
                    StringBuilder c = new StringBuilder();
                    if (!v.director.isEmpty()) c.append("Yönetmen: ").append(v.director);
                    if (!v.cast.isEmpty()) c.append(c.length() > 0 ? "\n" : "").append("Oyuncular: ").append(v.cast);
                    ((TextView) findViewById(R.id.dCast)).setText(c);
                    if (!v.backdrop.isEmpty()) Images.load(findViewById(R.id.backdrop), v.backdrop, 960);
                    else Images.load(findViewById(R.id.backdrop), item.logo, 480);
                }

                @Override
                public void fail(String m) {
                    Images.load(findViewById(R.id.backdrop), item.logo, 480);
                }
            });
        }
        btnPlay.requestFocus();
    }

    private String metaLine(Repo.VodInfo v) {
        StringBuilder s = new StringBuilder();
        if (v != null && !v.year.isEmpty()) s.append(v.year);
        if (v != null && !v.duration.isEmpty()) s.append(s.length() > 0 ? "  ·  " : "").append(v.duration);
        if (v != null && !v.genre.isEmpty()) s.append(s.length() > 0 ? "  ·  " : "").append(v.genre);
        String r = v != null && !v.rating.isEmpty() ? v.rating : item.rating;
        if (!r.isEmpty() && !"0".equals(r)) s.append(s.length() > 0 ? "  ·  " : "").append("★ ").append(r);
        if (s.length() == 0) s.append(item.group);
        return s.toString();
    }

    private void refreshButtons() {
        long pos = store.position(item.url);
        if (pos > 30000) {
            btnPlay.setText("▶  Devam et (" + fmt(pos) + ")");
            btnRestart.setVisibility(View.VISIBLE);
        } else {
            btnPlay.setText("▶  İzle");
            btnRestart.setVisibility(View.GONE);
        }
        btnFav.setText(store.isFav(item) ? "★  Favoride" : "☆  Favori");
    }

    private static String fmt(long ms) {
        long s = ms / 1000;
        return s >= 3600 ? String.format(java.util.Locale.ROOT, "%d:%02d:%02d", s / 3600, s / 60 % 60, s % 60)
                : String.format(java.util.Locale.ROOT, "%d:%02d", s / 60, s % 60);
    }

    private void play() {
        startActivity(new Intent(this, PlayerActivity.class));
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (item != null) refreshButtons();
    }
}
