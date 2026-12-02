package com.adnsahin.iptvtv;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.ProgressBar;
import android.widget.TextView;

import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import java.util.ArrayList;
import java.util.List;

/** Dizi bölümleri: solda sezonlar, sağda resimli ve konulu bölüm kartları. */
public class EpisodesActivity extends Activity {
    private Store store;
    private Repo.Catalog catalog;
    private final List<String> seasons = new ArrayList<>();
    private final List<Item> shownEps = new ArrayList<>();
    private int season;
    private RecyclerView seasonList, episodeList;
    private TextView status;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        Item show = Session.show;
        if (show == null) {
            finish();
            return;
        }
        setContentView(R.layout.activity_episodes);
        store = new Store(this);
        ((TextView) findViewById(R.id.showTitle)).setText(show.name);
        status = findViewById(R.id.epStatus);
        seasonList = findViewById(R.id.seasonList);
        episodeList = findViewById(R.id.episodeList);
        seasonList.setLayoutManager(new LinearLayoutManager(this));
        episodeList.setLayoutManager(new LinearLayoutManager(this));
        seasonList.setItemAnimator(null);
        episodeList.setItemAnimator(null);
        seasonList.setAdapter(seasonAdapter);
        episodeList.setAdapter(episodeAdapter);

        status.setText("Bölümler yükleniyor...");
        Store.Account acc = store.account();
        if (acc == null) return;
        new Repo(this, acc).episodes(show, new Repo.Cb<Repo.Catalog>() {
            @Override
            public void ok(Repo.Catalog c) {
                catalog = c;
                seasons.clear();
                seasons.addAll(c.cats);
                status.setVisibility(View.GONE);
                seasonAdapter.notifyDataSetChanged();
                selectSeason(0);
                seasonList.post(() -> {
                    View v = seasonList.getLayoutManager() != null ? seasonList.getLayoutManager().findViewByPosition(0) : null;
                    if (v != null) v.requestFocus();
                });
            }

            @Override
            public void fail(String m) {
                status.setText(m);
            }
        });
    }

    private void selectSeason(int i) {
        if (catalog == null || i < 0 || i >= seasons.size()) return;
        int old = season;
        season = i;
        seasonAdapter.notifyItemChanged(old);
        seasonAdapter.notifyItemChanged(i);
        shownEps.clear();
        List<Item> l = catalog.byCat.get(seasons.get(i));
        if (l != null) shownEps.addAll(l);
        episodeAdapter.notifyDataSetChanged();
        episodeList.scrollToPosition(0);
    }

    private void play(Item ep) {
        // oynatıcıya tüm sezonlar sırayla verilir: bölüm bitince sıradaki (sonraki sezon dahil) başlar
        Session.list = new ArrayList<>(catalog.all);
        Session.index = Math.max(0, catalog.all.indexOf(ep));
        Session.title = Session.show.name;
        startActivity(new Intent(this, PlayerActivity.class));
    }

    @Override
    protected void onResume() {
        super.onResume();
        episodeAdapter.notifyItemRangeChanged(0, shownEps.size());   // izleme çubukları güncellensin
    }

    private final RecyclerView.Adapter<RecyclerView.ViewHolder> seasonAdapter = new RecyclerView.Adapter<RecyclerView.ViewHolder>() {
        @Override
        public RecyclerView.ViewHolder onCreateViewHolder(ViewGroup p, int t) {
            View v = LayoutInflater.from(p.getContext()).inflate(R.layout.item_season, p, false);
            RecyclerView.ViewHolder h = new RecyclerView.ViewHolder(v) {
            };
            v.setOnFocusChangeListener((x, has) -> {
                if (has && h.getBindingAdapterPosition() >= 0 && h.getBindingAdapterPosition() != season) selectSeason(h.getBindingAdapterPosition());
            });
            v.setOnClickListener(x -> {
                selectSeason(h.getBindingAdapterPosition());
                episodeList.post(() -> {
                    View first = episodeList.getLayoutManager() != null ? episodeList.getLayoutManager().findViewByPosition(0) : null;
                    if (first != null) first.requestFocus();
                });
            });
            return h;
        }

        @Override
        public void onBindViewHolder(RecyclerView.ViewHolder h, int i) {
            TextView t = (TextView) h.itemView;
            t.setText(seasons.get(i).replace("Sezon ", "Sezon "));
            t.setTextColor(getResources().getColor(i == season ? R.color.accent : R.color.text));
        }

        @Override
        public int getItemCount() {
            return seasons.size();
        }
    };

    private final RecyclerView.Adapter<RecyclerView.ViewHolder> episodeAdapter = new RecyclerView.Adapter<RecyclerView.ViewHolder>() {
        @Override
        public RecyclerView.ViewHolder onCreateViewHolder(ViewGroup p, int t) {
            View v = LayoutInflater.from(p.getContext()).inflate(R.layout.item_episode, p, false);
            RecyclerView.ViewHolder h = new RecyclerView.ViewHolder(v) {
            };
            v.setOnClickListener(x -> {
                int pos = h.getBindingAdapterPosition();
                if (pos >= 0 && pos < shownEps.size()) play(shownEps.get(pos));
            });
            return h;
        }

        @Override
        public void onBindViewHolder(RecyclerView.ViewHolder h, int i) {
            Item ep = shownEps.get(i);
            View v = h.itemView;
            ((TextView) v.findViewById(R.id.epNum)).setText(String.valueOf(ep.num > 0 ? ep.num : i + 1));
            ((TextView) v.findViewById(R.id.epTitle)).setText(ep.name);
            String plot = ep.plot.isEmpty() ? (ep.duration.isEmpty() ? "" : "Süre: " + ep.duration) : ep.plot;
            ((TextView) v.findViewById(R.id.epPlot)).setText(plot);
            Images.load((ImageView) v.findViewById(R.id.thumb), ep.logo, 352);
            ProgressBar pb = v.findViewById(R.id.epProgress);
            long pos = store.position(ep.url), dur = store.duration(ep.url);
            pb.setVisibility(pos > 0 && dur > 0 ? View.VISIBLE : View.GONE);
            if (dur > 0) pb.setProgress((int) (pos * 100 / dur));
        }

        @Override
        public int getItemCount() {
            return shownEps.size();
        }
    };
}
