package com.adnsahin.iptvtv;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.KeyEvent;
import android.view.View;
import android.widget.EditText;
import android.widget.TextView;
import android.widget.Toast;

import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public class MainActivity extends Activity {
    private static final int FAV = 9;
    private static final String ALL = "Tümü", RECENT = "Son izlenenler";

    private Store store;
    private Repo repo;
    private String accountStamp = "";

    private int mode = Item.LIVE;
    private final Map<Integer, Repo.Catalog> catalogs = new HashMap<>();
    private final Map<Integer, String> lastCat = new HashMap<>();
    private Repo.Catalog shown;              // şu an listelenen katalog (bölüm modunda dizinin bölümleri)
    private final List<String> catNames = new ArrayList<>();
    private String currentCat = ALL;
    private Item openShow;                   // bölümleri açık dizi
    private int loadToken;

    private TextView title, status, accountInfo;
    private EditText search;
    private RecyclerView catList, itemList;
    private Adapters.CatAdapter catAdapter;
    private Adapters.ItemAdapter itemAdapter;
    private final TextView[] nav = new TextView[5];

    private final Handler ui = new Handler(Looper.getMainLooper());
    private Runnable pendingCat;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        setContentView(R.layout.activity_main);
        store = new Store(this);

        title = findViewById(R.id.title);
        status = findViewById(R.id.status);
        accountInfo = findViewById(R.id.accountInfo);
        search = findViewById(R.id.search);
        catList = findViewById(R.id.catList);
        itemList = findViewById(R.id.itemList);

        nav[0] = findViewById(R.id.navLive);
        nav[1] = findViewById(R.id.navVod);
        nav[2] = findViewById(R.id.navSeries);
        nav[3] = findViewById(R.id.navFav);
        nav[4] = findViewById(R.id.navSettings);
        int[] modes = {Item.LIVE, Item.VOD, Item.SERIES, FAV};
        for (int i = 0; i < 4; i++) {
            final int m = modes[i];
            nav[i].setOnClickListener(v -> setMode(m, true));
        }
        nav[4].setOnClickListener(v -> startActivity(new Intent(this, SetupActivity.class)));

        catList.setLayoutManager(new LinearLayoutManager(this));
        catAdapter = new Adapters.CatAdapter(
                i -> {   // odak değişince kısa bir gecikmeyle içerik güncellenir
                    if (pendingCat != null) ui.removeCallbacks(pendingCat);
                    pendingCat = () -> pickCat(i);
                    ui.postDelayed(pendingCat, 280);
                },
                i -> {
                    if (pendingCat != null) ui.removeCallbacks(pendingCat);
                    pickCat(i);
                    itemList.post(() -> {
                        View first = itemList.getLayoutManager() != null ? itemList.getLayoutManager().findViewByPosition(0) : null;
                        if (first != null) first.requestFocus();
                    });
                });
        catList.setAdapter(catAdapter);

        itemAdapter = new Adapters.ItemAdapter(store, this::openItem, this::toggleFav);
        itemList.setAdapter(itemAdapter);
        itemList.setItemAnimator(null);
        itemList.setHasFixedSize(true);

        search.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence s, int a, int b, int c) {
            }

            public void onTextChanged(CharSequence s, int a, int b, int c) {
            }

            public void afterTextChanged(Editable e) {
                ui.removeCallbacks(searchRun);
                ui.postDelayed(searchRun, 300);
            }
        });
    }

    private final Runnable searchRun = this::showItems;

    @Override
    protected void onResume() {
        super.onResume();
        Store.Account acc = store.account();
        if (acc == null) {
            startActivity(new Intent(this, SetupActivity.class));
            return;
        }
        String stamp = acc.type + acc.server + acc.user + acc.pass + acc.m3u;
        if (!stamp.equals(accountStamp)) {   // ilk açılış ya da hesap değişti
            accountStamp = stamp;
            repo = new Repo(this, acc);
            catalogs.clear();
            accountInfo.setText(acc.label());
            setMode(Item.LIVE, false);
            nav[0].requestFocus();
        } else if (shown != null) {
            itemAdapter.notifyDataSetChanged();   // favori/izleme durumları güncellensin
            if (mode == Item.LIVE && RECENT.equals(currentCat)) showItems();
        }
    }

    // ------------------------------------------------------------------ bölüm seçimi

    private void setMode(int m, boolean userAction) {
        mode = m;
        openShow = null;
        search.setText("");
        for (int i = 0; i < 4; i++) nav[i].setSelected(i == navIndex(m));
        title.setText(m == Item.LIVE ? "Canlı TV" : m == Item.VOD ? "Filmler" : m == Item.SERIES ? "Diziler" : "Favoriler");
        search.setHint(m == Item.LIVE ? "🔍  Kanal ara..." : m == Item.VOD ? "🔍  Film ara..." : m == Item.SERIES ? "🔍  Dizi ara..." : "🔍  Ara...");

        if (m == FAV) {
            showCatalog(favCatalog());
            return;
        }
        Repo.Catalog c = catalogs.get(m);
        if (c != null) {
            showCatalog(c);
            return;
        }
        load(m, false);
    }

    private void load(int m, boolean refresh) {
        final int token = ++loadToken;
        shown = null;
        catAdapter.set(new ArrayList<>(), -1);
        itemAdapter.set(new ArrayList<>(), false, 0);
        setStatus(m == Item.LIVE ? "Kanallar yükleniyor..." : m == Item.VOD ? "Filmler yükleniyor..." : "Diziler yükleniyor...");
        repo.catalog(m, refresh, new Repo.Cb<Repo.Catalog>() {
            @Override
            public void ok(Repo.Catalog c) {
                catalogs.put(m, c);
                if (token == loadToken && mode == m) showCatalog(c);
            }

            @Override
            public void fail(String msg) {
                if (token == loadToken && mode == m) setStatus(msg + "\n\nTekrar denemek için menüden bölümü yeniden seçin.");
            }
        });
    }

    private int navIndex(int m) {
        return m == Item.LIVE ? 0 : m == Item.VOD ? 1 : m == Item.SERIES ? 2 : 3;
    }

    private Repo.Catalog favCatalog() {
        Repo.Catalog c = new Repo.Catalog();
        String[] names = {"Kanallar", "Filmler", "Diziler", "Bölümler"};
        for (Item f : store.favs()) {
            Item copy = Item.fromJson(f.toJson());
            copy.group = names[Math.max(0, Math.min(3, f.kind))];
            List<Item> l = c.byCat.get(copy.group);   // computeIfAbsent API 24 ister
            if (l == null) {
                l = new ArrayList<>();
                c.byCat.put(copy.group, l);
            }
            l.add(copy);
            c.all.add(copy);
        }
        List<String> order = new ArrayList<>();
        for (String n : names) if (c.byCat.containsKey(n)) order.add(n);
        c.cats.clear();
        c.cats.addAll(order);
        return c;
    }

    // ------------------------------------------------------------------ kategoriler

    private void showCatalog(Repo.Catalog c) {
        shown = c;
        catNames.clear();
        List<Adapters.Cat> cats = new ArrayList<>();
        if (openShow != null) {
            catNames.add("◀ Geri");
            cats.add(new Adapters.Cat("◀  Tüm diziler", -1));
        }
        catNames.add(ALL);
        cats.add(new Adapters.Cat(ALL, c.all.size()));
        if (mode == Item.LIVE && openShow == null && !store.recent().isEmpty()) {
            catNames.add(RECENT);
            cats.add(new Adapters.Cat("🕘  " + RECENT, -1));
        }
        for (String n : c.cats) {
            List<Item> l = c.byCat.get(n);
            if (l == null) continue;
            catNames.add(n);
            cats.add(new Adapters.Cat(n, l.size()));
        }
        // önceki seçili kategoriye dön; yoksa ilk gerçek kategori
        String want = openShow != null ? ALL : lastCat.get(mode);
        int sel = want != null ? catNames.indexOf(want) : -1;
        if (sel < 0) sel = Math.min(catNames.size() - 1, catNames.indexOf(ALL) + (c.cats.size() > 1 && mode != FAV ? 1 : 0));
        if (mode == Item.LIVE && sel >= 0 && RECENT.equals(catNames.get(sel)) && store.recent().isEmpty()) sel = 0;
        catAdapter.set(cats, sel);
        currentCat = sel >= 0 ? catNames.get(sel) : ALL;
        catList.scrollToPosition(Math.max(0, sel));
        showItems();
    }

    private void pickCat(int i) {
        if (i < 0 || i >= catNames.size()) return;
        String n = catNames.get(i);
        if ("◀ Geri".equals(n)) {
            closeShow();
            return;
        }
        if (n.equals(currentCat)) return;
        currentCat = n;
        if (openShow == null) lastCat.put(mode, n);
        catAdapter.select(i);
        if (search.length() > 0) search.setText("");
        showItems();
    }

    // ------------------------------------------------------------------ içerik

    private void showItems() {
        if (shown == null) return;
        String q = Item.fold(search.getText().toString().trim());
        List<Item> src;
        if (!q.isEmpty()) {
            src = shown.all;   // arama tüm kategorilerde
        } else if (RECENT.equals(currentCat)) {
            src = new ArrayList<>();
            Map<String, Item> byUrl = new HashMap<>();
            for (Item it : shown.all) byUrl.put(it.url, it);
            for (String u : store.recent()) if (byUrl.containsKey(u)) src.add(byUrl.get(u));
        } else if (ALL.equals(currentCat)) {
            src = shown.all;
        } else {
            src = shown.byCat.get(currentCat);
            if (src == null) src = new ArrayList<>();
        }
        List<Item> out;
        if (q.isEmpty()) out = src;
        else {
            out = new ArrayList<>();
            for (Item it : src) if (it.search.contains(q)) out.add(it);
        }

        boolean posters = openShow == null && (mode == Item.VOD || mode == Item.SERIES
                || (mode == FAV && !"Kanallar".equals(currentCat)));
        if (posters) {
            int w = itemList.getWidth() > 0 ? itemList.getWidth() : getResources().getDisplayMetrics().widthPixels / 2;
            float dp = getResources().getDisplayMetrics().density;
            int span = Math.max(3, (int) (w / (150 * dp)));
            itemList.setLayoutManager(new GridLayoutManager(this, span));
            itemAdapter.set(out, true, (int) (w / (float) span - 26 * dp));
        } else {
            itemList.setLayoutManager(new LinearLayoutManager(this));
            itemAdapter.set(out, false, 0);
        }
        itemList.scrollToPosition(0);
        if (out.isEmpty()) setStatus(q.isEmpty() ? "Bu kategoride içerik yok." : "\"" + search.getText() + "\" için sonuç yok.");
        else setStatus(null);
    }

    private void setStatus(String s) {
        status.setText(s);
        status.setVisibility(s == null ? View.GONE : View.VISIBLE);
    }

    private void openItem(int pos) {
        List<Item> items = itemAdapter.items();
        if (pos >= items.size()) return;
        Item it = items.get(pos);
        if (it.kind == Item.SERIES) {
            openSeries(it);
            return;
        }
        Session.list = new ArrayList<>(items);
        Session.index = pos;
        Session.title = openShow != null ? openShow.name : currentCat;
        startActivity(new Intent(this, PlayerActivity.class));
    }

    private void openSeries(Item show) {
        final int token = ++loadToken;
        setStatus(show.name + " bölümleri yükleniyor...");
        itemAdapter.set(new ArrayList<>(), false, 0);
        repo.episodes(show, new Repo.Cb<Repo.Catalog>() {
            @Override
            public void ok(Repo.Catalog c) {
                if (token != loadToken) return;
                openShow = show;
                title.setText(show.name);
                showCatalog(c);
                catList.post(() -> {
                    View v = catList.getLayoutManager() != null ? catList.getLayoutManager().findViewByPosition(1) : null;
                    if (v != null) v.requestFocus();
                });
            }

            @Override
            public void fail(String msg) {
                if (token == loadToken) setStatus(msg);
            }
        });
    }

    private void closeShow() {
        openShow = null;
        setMode(mode, false);
    }

    private void toggleFav(int pos) {
        List<Item> items = itemAdapter.items();
        if (pos >= items.size()) return;
        boolean added = store.toggleFav(items.get(pos));
        Toast.makeText(this, added ? "★ Favorilere eklendi" : "Favorilerden çıkarıldı", Toast.LENGTH_SHORT).show();
        if (mode == FAV) setMode(FAV, false);
        else itemAdapter.notifyItemChanged(pos);
    }

    @Override
    public boolean onKeyDown(int keyCode, KeyEvent e) {
        // Kumandadaki menü tuşu: odaktaki öğeyi favoriye ekle/çıkar
        if (keyCode == KeyEvent.KEYCODE_MENU || keyCode == KeyEvent.KEYCODE_BOOKMARK) {
            View f = getCurrentFocus();
            if (f != null && f.getParent() == itemList) {
                toggleFav(itemList.getChildAdapterPosition(f));
                return true;
            }
        }
        if (keyCode == KeyEvent.KEYCODE_BACK) {
            if (openShow != null) {
                closeShow();
                return true;
            }
            if (search.length() > 0) {
                search.setText("");
                return true;
            }
            View f = getCurrentFocus();
            if (f != null && f.getParent() == itemList) {   // içerikten geri: kategorilere dön
                catList.requestFocus();
                return true;
            }
        }
        return super.onKeyDown(keyCode, e);
    }
}
