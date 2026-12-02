package com.adnsahin.iptvtv;

import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.recyclerview.widget.RecyclerView;

import java.util.ArrayList;
import java.util.List;

/** Kategori ve içerik listeleri. */
public final class Adapters {
    private Adapters() {
    }

    public interface OnPick {
        void pick(int position);
    }

    // ------------------------------------------------------------------ kategoriler

    public static final class Cat {
        public final String name;
        public final int count;

        public Cat(String name, int count) {
            this.name = name;
            this.count = count;
        }
    }

    public static final class CatAdapter extends RecyclerView.Adapter<CatAdapter.H> {
        private final List<Cat> data = new ArrayList<>();
        private int selected = -1;
        private final OnPick onFocus, onClick;

        public CatAdapter(OnPick onFocus, OnPick onClick) {
            this.onFocus = onFocus;
            this.onClick = onClick;
        }

        public void set(List<Cat> cats, int sel) {
            data.clear();
            data.addAll(cats);
            selected = sel;
            notifyDataSetChanged();
        }

        public void select(int i) {
            int old = selected;
            selected = i;
            if (old >= 0) notifyItemChanged(old);
            if (i >= 0) notifyItemChanged(i);
        }

        public Cat get(int i) {
            return data.get(i);
        }

        @Override
        public int getItemCount() {
            return data.size();
        }

        @Override
        public H onCreateViewHolder(ViewGroup p, int t) {
            return new H(LayoutInflater.from(p.getContext()).inflate(R.layout.item_category, p, false));
        }

        @Override
        public void onBindViewHolder(H h, int i) {
            Cat c = data.get(i);
            h.name.setText(c.name);
            h.count.setText(c.count >= 0 ? String.valueOf(c.count) : "");
            h.itemView.setSelected(i == selected);
            // seçili kategori sarı yazılır
            int color = androidx.core.content.ContextCompat.getColor(h.itemView.getContext(), i == selected ? R.color.accent : R.color.text);
            h.name.setTextColor(color);
            h.count.setTextColor(color);
        }

        final class H extends RecyclerView.ViewHolder {
            final TextView name, count;

            H(View v) {
                super(v);
                name = v.findViewById(R.id.name);
                count = v.findViewById(R.id.count);
                v.setOnFocusChangeListener((view, has) -> {
                    if (has && getBindingAdapterPosition() >= 0) onFocus.pick(getBindingAdapterPosition());
                });
                v.setOnClickListener(view -> {
                    if (getBindingAdapterPosition() >= 0) onClick.pick(getBindingAdapterPosition());
                });
            }
        }
    }

    // ------------------------------------------------------------------ kanallar / afişler

    public static final class ItemAdapter extends RecyclerView.Adapter<ItemAdapter.H> {
        private final List<Item> data = new ArrayList<>();
        private final Store store;
        private final OnPick onClick, onLong, onFocus;
        private boolean posters, ranked, showGroup;

        /** Arama sonuçlarında kanalın kategorisi de görünsün. */
        public void setShowGroup(boolean v) {
            showGroup = v;
        }
        private int posterW;
        private String playingUrl;

        public ItemAdapter(Store store, OnPick onClick, OnPick onLong, OnPick onFocus) {
            this.store = store;
            this.onClick = onClick;
            this.onLong = onLong;
            this.onFocus = onFocus;
        }

        public void set(List<Item> items, boolean posters, int posterW) {
            set(items, posters, posterW, false);
        }

        /** ranked: ilk 10 afişe "#1, #2..." sıra rozeti (Popüler). */
        public void set(List<Item> items, boolean posters, int posterW, boolean ranked) {
            data.clear();
            data.addAll(items);
            this.posters = posters;
            this.posterW = posterW;
            this.ranked = ranked;
            notifyDataSetChanged();
        }

        /** Önizlemede oynayan kanalı vurgula. */
        public void setPlaying(String url) {
            // yalnızca değişen satırları yenile; tüm listeyi yenilemek kumanda odağını kaybettirir
            String old = playingUrl;
            playingUrl = url;
            for (int i = 0; i < data.size(); i++) {
                String u = data.get(i).url;
                if (u.equals(old) || u.equals(url)) notifyItemChanged(i);
            }
        }

        /** Favori/izleme durumlarını odağı koruyarak yenile. */
        public void refresh() {
            notifyItemRangeChanged(0, data.size());
        }

        public List<Item> items() {
            return data;
        }

        @Override
        public int getItemViewType(int position) {
            return posters ? 1 : 0;
        }

        @Override
        public int getItemCount() {
            return data.size();
        }

        @Override
        public H onCreateViewHolder(ViewGroup p, int type) {
            View v = LayoutInflater.from(p.getContext())
                    .inflate(type == 1 ? R.layout.item_poster : R.layout.item_channel, p, false);
            return new H(v);
        }

        @Override
        public void onBindViewHolder(H h, int i) {
            Item it = data.get(i);
            h.name.setText(it.name);
            h.fav.setVisibility(store.isFav(it) ? View.VISIBLE : View.GONE);
            if (posters) {
                ViewGroup.LayoutParams lp = h.logo.getLayoutParams();
                int target = (int) (posterW * 1.45f);
                if (lp.height != target) {
                    lp.height = target;
                    h.logo.setLayoutParams(lp);
                }
                String badge = it.kind == Item.SERIES ? "DİZİ" : it.ext.isEmpty() ? "" : it.ext.toUpperCase();
                h.badge.setText(badge);
                h.badge.setVisibility(badge.isEmpty() ? View.GONE : View.VISIBLE);
                h.sub.setText(it.ratingValue() <= 0 ? it.group
                        : "★ " + String.format(java.util.Locale.ROOT, "%.1f", it.ratingValue()) + "  ·  " + it.group);
                h.rank.setVisibility(ranked && i < 10 ? View.VISIBLE : View.GONE);
                h.rank.setText("#" + (i + 1));
                long pos = it.url.isEmpty() ? 0 : store.position(it.url), dur = it.url.isEmpty() ? 0 : store.duration(it.url);
                h.progress.setVisibility(pos > 0 && dur > 0 ? View.VISIBLE : View.GONE);
                if (dur > 0) h.progress.setProgress((int) (pos * 100 / dur));
                Images.load(h.logo, it.logo, Math.max(posterW, 200));
            } else {
                h.num.setText(String.valueOf(it.num > 0 ? it.num : i + 1));   // sağlayıcının kanal numarası
                h.sub.setText(it.group);
                h.sub.setVisibility(showGroup ? View.VISIBLE : View.GONE);
                boolean on = it.url.equals(playingUrl);
                int color = androidx.core.content.ContextCompat.getColor(h.itemView.getContext(), on ? R.color.accent : R.color.text);
                h.name.setTextColor(color);   // oynayan kanal sarı yazılır
                h.num.setTextColor(color);
                Images.load(h.logo, it.logo, 120);
            }
        }

        final class H extends RecyclerView.ViewHolder {
            final TextView name, sub, fav, num, badge, rank;
            final View live;
            final android.widget.ProgressBar progress;
            final ImageView logo;

            H(View v) {
                super(v);
                name = v.findViewById(R.id.name);
                sub = v.findViewById(R.id.sub);
                fav = v.findViewById(R.id.fav);
                num = v.findViewById(R.id.num);
                badge = v.findViewById(R.id.badge);
                logo = v.findViewById(R.id.logo);
                rank = v.findViewById(R.id.rank);
                live = v.findViewById(R.id.live);
                progress = v.findViewById(R.id.progress);
                v.setOnClickListener(view -> {
                    if (getBindingAdapterPosition() >= 0) onClick.pick(getBindingAdapterPosition());
                });
                v.setOnLongClickListener(view -> {
                    if (getBindingAdapterPosition() >= 0) onLong.pick(getBindingAdapterPosition());
                    return true;
                });
                // odaktaki afiş hafifçe büyüsün
                v.setOnFocusChangeListener((view, has) -> {
                    // yalnızca afişler büyür; satırlarda büyütme ekranda iz bırakabiliyor
                    if (posters) {
                        float s = has ? 1.06f : 1f;
                        view.animate().scaleX(s).scaleY(s).setDuration(120).start();
                        view.setElevation(has ? 8f : 0f);
                    }
                    if (has && getBindingAdapterPosition() >= 0) onFocus.pick(getBindingAdapterPosition());
                });
            }
        }
    }
}
