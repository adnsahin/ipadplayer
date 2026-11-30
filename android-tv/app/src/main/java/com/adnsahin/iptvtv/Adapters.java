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
        private final OnPick onClick, onLong;
        private boolean posters;
        private int posterW;

        public ItemAdapter(Store store, OnPick onClick, OnPick onLong) {
            this.store = store;
            this.onClick = onClick;
            this.onLong = onLong;
        }

        public void set(List<Item> items, boolean posters, int posterW) {
            data.clear();
            data.addAll(items);
            this.posters = posters;
            this.posterW = posterW;
            notifyDataSetChanged();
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
                h.sub.setText(it.rating.isEmpty() || "0".equals(it.rating) ? it.group : "★ " + it.rating + "  ·  " + it.group);
                Images.load(h.logo, it.logo, Math.max(posterW, 200));
            } else {
                h.num.setText(String.valueOf(i + 1));
                h.sub.setText(it.group);
                Images.load(h.logo, it.logo, 168);
            }
        }

        final class H extends RecyclerView.ViewHolder {
            final TextView name, sub, fav, num, badge;
            final ImageView logo;

            H(View v) {
                super(v);
                name = v.findViewById(R.id.name);
                sub = v.findViewById(R.id.sub);
                fav = v.findViewById(R.id.fav);
                num = v.findViewById(R.id.num);
                badge = v.findViewById(R.id.badge);
                logo = v.findViewById(R.id.logo);
                v.setOnClickListener(view -> {
                    if (getBindingAdapterPosition() >= 0) onClick.pick(getBindingAdapterPosition());
                });
                v.setOnLongClickListener(view -> {
                    if (getBindingAdapterPosition() >= 0) onLong.pick(getBindingAdapterPosition());
                    return true;
                });
                // odaktaki afiş hafifçe büyüsün
                v.setOnFocusChangeListener((view, has) -> {
                    float s = has ? (posters ? 1.06f : 1.015f) : 1f;
                    view.animate().scaleX(s).scaleY(s).setDuration(120).start();
                    view.setElevation(has ? 8f : 0f);
                });
            }
        }
    }
}
