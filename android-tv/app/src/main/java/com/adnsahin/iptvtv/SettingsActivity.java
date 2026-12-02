package com.adnsahin.iptvtv;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.os.Bundle;
import android.text.InputType;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.TextView;
import android.widget.Toast;

import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Ayarlar: kutucuk ızgarası (liste, ebeveyn kontrolü, kategori gizleme, geçmiş, oynatıcı). */
public class SettingsActivity extends Activity {
    private static final String[] BUFFER = {"Normal", "Büyük", "Çok büyük"};
    private static final String[] ASPECT = {"Sığdır", "Ekranı doldur", "Yakınlaştır"};
    private static final String[] LIVE_SORT = {"Sağlayıcı sırası", "A-Z", "Z-A"};
    private static final String[] SUB = {"Küçük", "Normal", "Büyük"};
    private static final String[] MODES = {"Canlı", "Film", "Dizi"};

    private Store store;
    private final List<Tile> tiles = new ArrayList<>();
    private RecyclerView grid;

    private static final class Tile {
        final String icon, title;
        final ValueFn value;
        final Runnable action;

        Tile(String icon, String title, ValueFn value, Runnable action) {
            this.icon = icon;
            this.title = title;
            this.value = value;
            this.action = action;
        }
    }

    private interface ValueFn {
        String get();
    }

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        setContentView(R.layout.activity_settings);
        store = new Store(this);

        tiles.add(new Tile("➕", "Liste ekle", () -> "", () -> startActivity(new Intent(this, SetupActivity.class))));
        tiles.add(new Tile("🔁", "Liste değiştir / düzenle", () -> {
            Store.Account a = store.account();
            return a != null ? a.label() : "";
        }, this::accountsDialog));
        tiles.add(new Tile("🔒", "Ebeveyn kontrolü", () -> lockedSummary(), this::parentalDialog));
        for (int m = 0; m < 3; m++) {
            final int mode = m;
            tiles.add(new Tile("🙈", MODES[m] + " kategorilerini gizle", () -> {
                int n = store.hidden(mode).size();
                return n == 0 ? "Hiçbiri gizli değil" : n + " kategori gizli";
            }, () -> categoryDialog(mode, false)));
        }
        tiles.add(new Tile("🧹", "Kanal geçmişini temizle", () -> store.recent().size() + " kanal", () -> confirm("Son izlenen kanallar silinsin mi?", () -> store.clearRecent())));
        tiles.add(new Tile("🧹", "Film / dizi geçmişini temizle", () -> store.inProgress().size() + " içerik", () -> confirm("Kaldığınız yer bilgileri silinsin mi?", () -> store.clearPositions())));
        tiles.add(new Tile("⇅", "Canlı yayın sıralama", () -> LIVE_SORT[store.getInt(Store.LIVE_SORT, 0)], () -> cycle(Store.LIVE_SORT, 3)));
        tiles.add(new Tile("📡", "Canlı yayın biçimi", () -> store.getBool(Store.LIVE_HLS) ? "HLS (m3u8)" : "MPEG-TS (önerilen)", () -> toggle(Store.LIVE_HLS)));
        tiles.add(new Tile("⏳", "Ön bellek (takılmaya karşı)", () -> BUFFER[store.getInt(Store.BUFFER, 1)], () -> cycle(Store.BUFFER, 3)));
        tiles.add(new Tile("🎞", "Kare hızını eşle (titremeye karşı)", () -> store.getBool(Store.AFR_OFF) ? "Kapalı" : "Açık (önerilen)", () -> toggle(Store.AFR_OFF)));
        tiles.add(new Tile("⛶", "Görüntü oranı", () -> ASPECT[store.getInt(Store.ASPECT, 0)], () -> cycle(Store.ASPECT, 3)));
        tiles.add(new Tile("▶", "Kanala tıklayınca", () -> store.getBool(Store.DIRECT) ? "Tam ekran" : "Önce önizleme", () -> toggle(Store.DIRECT)));
        tiles.add(new Tile("↗", "Harici oynatıcı (filmler)", () -> store.getBool(Store.EXTERNAL) ? "Açık (VLC, MX vb.)" : "Kapalı", () -> toggle(Store.EXTERNAL)));
        tiles.add(new Tile("💬", "Altyazı boyutu", () -> SUB[store.getInt(Store.SUB_SIZE, 1)], () -> cycle(Store.SUB_SIZE, 3)));
        tiles.add(new Tile("⟳", "Listeyi yenile", () -> "Sunucudan yeniden indir", () -> {
            Store.Account a = store.account();
            if (a != null) new Repo(this, a).clearCache();
            store.setInt("reload", store.getInt("reload", 0) + 1);
            Toast.makeText(this, "Listeler yeniden indirilecek", Toast.LENGTH_SHORT).show();
        }));

        grid = findViewById(R.id.settingsGrid);
        grid.setLayoutManager(new GridLayoutManager(this, 4));
        grid.setItemAnimator(null);
        grid.setAdapter(adapter);
        try {
            ((TextView) findViewById(R.id.version)).setText("IPTV Player+ v" + getPackageManager().getPackageInfo(getPackageName(), 0).versionName);
        } catch (Exception ignored) {
        }
        grid.post(() -> {
            View first = grid.getLayoutManager() != null ? grid.getLayoutManager().findViewByPosition(0) : null;
            if (first != null) first.requestFocus();
        });
    }

    @Override
    protected void onResume() {
        super.onResume();
        adapter.notifyItemRangeChanged(0, tiles.size());
    }

    private void refresh() {
        adapter.notifyItemRangeChanged(0, tiles.size());   // odak korunur
    }

    private void cycle(String key, int n) {
        int def = Store.BUFFER.equals(key) || Store.SUB_SIZE.equals(key) ? 1 : 0;
        store.setInt(key, (store.getInt(key, def) + 1) % n);
        refresh();
    }

    private void toggle(String key) {
        store.setBool(key, !store.getBool(key));
        refresh();
    }

    private void confirm(String q, Runnable r) {
        new AlertDialog.Builder(this, MainActivity.DIALOG_THEME)
                .setTitle(q)
                .setPositiveButton("Evet", (d, w) -> {
                    r.run();
                    refresh();
                    Toast.makeText(this, "Temizlendi", Toast.LENGTH_SHORT).show();
                })
                .setNegativeButton("Vazgeç", null)
                .show();
    }

    private String lockedSummary() {
        int n = store.locked(0).size() + store.locked(1).size() + store.locked(2).size();
        return n == 0 ? "Kilitli kategori yok" : n + " kategori kilitli";
    }

    // ------------------------------------------------------------------ hesaplar

    private void accountsDialog() {
        final List<Store.Account> accs = store.accounts();
        Store.Account active = store.account();
        String[] rows = new String[accs.size()];
        for (int i = 0; i < accs.size(); i++) {
            rows[i] = (active != null && accs.get(i).id.equals(active.id) ? "✓  " : "     ") + accs.get(i).label();
        }
        new AlertDialog.Builder(this, MainActivity.DIALOG_THEME)
                .setTitle("Listeler")
                .setItems(rows, (d, w) -> accountMenu(accs.get(w)))
                .setPositiveButton("➕ Yeni liste", (d, w) -> startActivity(new Intent(this, SetupActivity.class)))
                .show();
    }

    private void accountMenu(Store.Account a) {
        new AlertDialog.Builder(this, MainActivity.DIALOG_THEME)
                .setTitle(a.label())
                .setItems(new String[]{"✓  Bu listeyi kullan", "✎  Düzenle", "🗑  Sil"}, (d, w) -> {
                    if (w == 0) {
                        store.setActive(a.id);
                        refresh();
                    } else if (w == 1) {
                        startActivity(new Intent(this, SetupActivity.class).putExtra("id", a.id));
                    } else {
                        confirm("\"" + a.label() + "\" silinsin mi?", () -> {
                            new Repo(this, a).clearCache();
                            store.deleteAccount(a.id);
                        });
                    }
                })
                .show();
    }

    // ------------------------------------------------------------------ ebeveyn kontrolü

    private void parentalDialog() {
        Dialogs.pin(this, store, "Ebeveyn kontrolü", () -> new AlertDialog.Builder(this, MainActivity.DIALOG_THEME)
                .setTitle("Ebeveyn kontrolü")
                .setItems(new String[]{"🔑  PIN değiştir", "🔒  Canlı kategorilerini kilitle", "🔒  Film kategorilerini kilitle", "🔒  Dizi kategorilerini kilitle"},
                        (d, w) -> {
                            if (w == 0) changePin();
                            else categoryDialog(w - 1, true);
                        })
                .show());
    }

    private void changePin() {
        EditText f = new EditText(this);
        f.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_VARIATION_PASSWORD);
        f.setHint("Yeni PIN (4 hane)");
        int pad = (int) (20 * getResources().getDisplayMetrics().density);
        f.setPadding(pad, pad / 2, pad, pad / 2);
        new AlertDialog.Builder(this, MainActivity.DIALOG_THEME)
                .setTitle("Yeni PIN")
                .setView(f)
                .setPositiveButton("Kaydet", (d, w) -> {
                    String v = f.getText().toString().trim();
                    if (v.length() < 4) {
                        Toast.makeText(this, "PIN en az 4 haneli olmalı", Toast.LENGTH_SHORT).show();
                        return;
                    }
                    store.setPin(v);
                    Toast.makeText(this, "PIN değişti", Toast.LENGTH_SHORT).show();
                })
                .setNegativeButton("Vazgeç", null)
                .show();
        f.requestFocus();
    }

    /** Kategori seçimi: gizle (locked=false) ya da PIN ile kilitle (locked=true). */
    private void categoryDialog(int mode, boolean locked) {
        Store.Account a = store.account();
        if (a == null) return;
        Toast.makeText(this, "Kategoriler yükleniyor...", Toast.LENGTH_SHORT).show();
        new Repo(this, a).catalog(mode, false, new Repo.Cb<Repo.Catalog>() {
            @Override
            public void ok(Repo.Catalog c) {
                final String[] names = c.cats.toArray(new String[0]);
                final Set<String> chosen = new HashSet<>(locked ? store.locked(mode) : store.hidden(mode));
                boolean[] checked = new boolean[names.length];
                for (int i = 0; i < names.length; i++) checked[i] = chosen.contains(names[i]);
                new AlertDialog.Builder(SettingsActivity.this, MainActivity.DIALOG_THEME)
                        .setTitle(MODES[mode] + (locked ? " · kilitlenecek kategoriler" : " · gizlenecek kategoriler"))
                        .setMultiChoiceItems(names, checked, (d, w, on) -> {
                            if (on) chosen.add(names[w]);
                            else chosen.remove(names[w]);
                        })
                        .setPositiveButton("Kaydet", (d, w) -> {
                            if (locked) store.setLocked(mode, chosen);
                            else store.setHidden(mode, chosen);
                            refresh();
                        })
                        .setNegativeButton("Vazgeç", null)
                        .show();
            }

            @Override
            public void fail(String m) {
                Toast.makeText(SettingsActivity.this, m, Toast.LENGTH_LONG).show();
            }
        });
    }

    // ------------------------------------------------------------------ ızgara

    private final RecyclerView.Adapter<RecyclerView.ViewHolder> adapter = new RecyclerView.Adapter<RecyclerView.ViewHolder>() {
        @Override
        public RecyclerView.ViewHolder onCreateViewHolder(ViewGroup p, int t) {
            View v = LayoutInflater.from(p.getContext()).inflate(R.layout.item_setting, p, false);
            RecyclerView.ViewHolder h = new RecyclerView.ViewHolder(v) {
            };
            v.setOnClickListener(x -> {
                int pos = h.getBindingAdapterPosition();
                if (pos >= 0) tiles.get(pos).action.run();
            });
            return h;
        }

        @Override
        public void onBindViewHolder(RecyclerView.ViewHolder h, int i) {
            Tile t = tiles.get(i);
            ((TextView) h.itemView.findViewById(R.id.sIcon)).setText(t.icon);
            ((TextView) h.itemView.findViewById(R.id.sTitle)).setText(t.title);
            String v = t.value.get();
            TextView val = h.itemView.findViewById(R.id.sValue);
            val.setText(v);
            val.setVisibility(v.isEmpty() ? View.GONE : View.VISIBLE);
        }

        @Override
        public int getItemCount() {
            return tiles.size();
        }
    };
}
