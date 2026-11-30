package com.adnsahin.iptvtv;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.KeyEvent;
import android.view.View;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.ui.PlayerView;
import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

public class MainActivity extends Activity {
    static final int FAV = 9;
    private static final String ALL = "Tümü", RECENT = "🕘  Son izlenenler", BACK = "◀  Tüm diziler";
    private static final String CONTINUE = "▶  İzlemeye devam", POPULAR = "🔥  Popüler", NEW = "🆕  Yeni eklenenler";
    static final int DIALOG_THEME = android.R.style.Theme_Material_Dialog_Alert;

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

    private TextView title, count, status, navAccount;
    private EditText search;
    private RecyclerView catList, itemList;
    private Adapters.CatAdapter catAdapter;
    private Adapters.ItemAdapter itemAdapter;
    private final TextView[] nav = new TextView[4];

    // önizleme paneli
    private View preview;
    private PlayerView pvPlayer;
    private ImageView pvLogo;
    private TextView pvName, pvNow, pvNowTime, pvNext, pvNowLabel;
    private ProgressBar pvProgress;
    private ExoPlayer previewPlayer;
    private Item focused, previewing;

    private final Handler ui = new Handler(Looper.getMainLooper());
    private Runnable pendingCat, pendingEpg;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        setContentView(R.layout.activity_main);
        store = new Store(this);

        title = findViewById(R.id.title);
        count = findViewById(R.id.count);
        status = findViewById(R.id.status);
        search = findViewById(R.id.search);
        catList = findViewById(R.id.catList);
        itemList = findViewById(R.id.itemList);
        navAccount = findViewById(R.id.navAccount);
        preview = findViewById(R.id.preview);
        pvPlayer = findViewById(R.id.pvPlayer);
        pvLogo = findViewById(R.id.pvLogo);
        pvName = findViewById(R.id.pvName);
        pvNow = findViewById(R.id.pvNow);
        pvNowTime = findViewById(R.id.pvNowTime);
        pvNext = findViewById(R.id.pvNext);
        pvNowLabel = findViewById(R.id.pvNowLabel);
        pvProgress = findViewById(R.id.pvProgress);

        nav[0] = findViewById(R.id.navLive);
        nav[1] = findViewById(R.id.navVod);
        nav[2] = findViewById(R.id.navSeries);
        nav[3] = findViewById(R.id.navFav);
        int[] modes = {Item.LIVE, Item.VOD, Item.SERIES, FAV};
        for (int i = 0; i < 4; i++) {
            final int m = modes[i];
            nav[i].setOnClickListener(v -> setMode(m));
        }
        findViewById(R.id.navSearch).setOnClickListener(v -> {
            search.requestFocus();
            android.view.inputmethod.InputMethodManager im =
                    (android.view.inputmethod.InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
            if (im != null) im.showSoftInput(search, 0);
        });
        findViewById(R.id.navSettings).setOnClickListener(v -> startActivity(new Intent(this, SettingsActivity.class)));
        navAccount.setOnClickListener(v -> accountDialog());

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
                    focusFirstItem();
                });
        catList.setAdapter(catAdapter);

        itemAdapter = new Adapters.ItemAdapter(store, this::openItem, this::onItemLong, this::itemFocused);
        itemList.setAdapter(itemAdapter);
        itemList.setItemAnimator(null);
        itemList.setHasFixedSize(true);

        Remote.dpadExit(search);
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
        String stamp = acc.id + acc.type + acc.server + acc.user + acc.pass + acc.m3u + store.getBool(Store.LIVE_HLS) + store.getInt("reload", 0);
        if (!stamp.equals(accountStamp)) {   // ilk açılış, hesap değişti ya da ayar değişti
            boolean first = accountStamp.isEmpty();
            accountStamp = stamp;
            repo = new Repo(this, acc);
            catalogs.clear();
            navAccount.setText("👤  " + acc.label() + "  ▾");
            setMode(Item.LIVE);
            if (first) nav[0].requestFocus();
        } else if (shown != null) {
            itemAdapter.refresh();   // favori/izleme durumları güncellensin (odak korunur)
            if (CONTINUE.equals(currentCat) || RECENT.equals(currentCat)) showItems();
        }
    }

    @Override
    protected void onStop() {
        super.onStop();
        stopPreview();
    }

    // ------------------------------------------------------------------ bölüm seçimi

    private void setMode(int m) {
        mode = m;
        openShow = null;
        stopPreview();
        search.setText("");
        for (int i = 0; i < 4; i++) nav[i].setSelected(i == navIndex(m));
        title.setText(m == Item.LIVE ? "Canlı TV" : m == Item.VOD ? "Filmler" : m == Item.SERIES ? "Diziler" : "Favoriler");
        search.setHint(m == Item.LIVE ? "🔍  Kanal ara..." : m == Item.VOD ? "🔍  Film ara..." : m == Item.SERIES ? "🔍  Dizi ara..." : "🔍  Ara...");
        preview.setVisibility(m == Item.LIVE ? View.VISIBLE : View.GONE);
        clearPreviewInfo();

        if (m == FAV) {
            showCatalog(favCatalog());
            return;
        }
        Repo.Catalog c = catalogs.get(m);
        if (c != null) {
            showCatalog(c);
            return;
        }
        load(m);
    }

    private void load(int m) {
        final int token = ++loadToken;
        shown = null;
        catAdapter.set(new ArrayList<>(), -1);
        itemAdapter.set(new ArrayList<>(), false, 0);
        count.setText("");
        setStatus(m == Item.LIVE ? "Kanallar yükleniyor..." : m == Item.VOD ? "Filmler yükleniyor..." : "Diziler yükleniyor...");
        repo.catalog(m, false, new Repo.Cb<Repo.Catalog>() {
            @Override
            public void ok(Repo.Catalog c) {
                catalogs.put(m, c);
                if (token == loadToken && mode == m) showCatalog(c);
            }

            @Override
            public void fail(String msg) {
                if (token == loadToken && mode == m) setStatus(msg + "\n\nTekrar denemek için soldan bölümü yeniden seçin.");
            }
        });
    }

    private int navIndex(int m) {
        return m == Item.LIVE ? 0 : m == Item.VOD ? 1 : m == Item.SERIES ? 2 : 3;
    }

    private Repo.Catalog favCatalog() {
        Repo.Catalog c = new Repo.Catalog();
        String[] names = {"📺  Kanallar", "🎬  Filmler", "🎞  Diziler", "▶  Bölümler"};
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
        for (String n : names) if (c.byCat.containsKey(n)) c.cats.add(n);
        return c;
    }

    // ------------------------------------------------------------------ kategoriler

    private void showCatalog(Repo.Catalog c) {
        shown = c;
        catNames.clear();
        List<Adapters.Cat> cats = new ArrayList<>();
        if (openShow != null) addCat(cats, BACK, -1);
        addCat(cats, ALL, c.all.size());
        if (openShow == null) {
            if (mode == Item.LIVE && !store.recent().isEmpty()) addCat(cats, RECENT, -1);
            if (mode == Item.VOD && !store.inProgress().isEmpty()) addCat(cats, CONTINUE, -1);
            if (mode == Item.VOD || mode == Item.SERIES) {
                addCat(cats, POPULAR, -1);
                addCat(cats, NEW, -1);
            }
        }
        for (String n : c.cats) {
            List<Item> l = c.byCat.get(n);
            if (l != null) addCat(cats, n, l.size());
        }
        // önceki seçili kategoriye dön; yoksa uygun bir başlangıç
        String want = openShow != null ? ALL : lastCat.get(mode);
        int sel = want != null ? catNames.indexOf(want) : -1;
        if (sel < 0) {
            if (mode == Item.VOD || mode == Item.SERIES) sel = catNames.indexOf(catNames.contains(CONTINUE) ? CONTINUE : POPULAR);
            else sel = Math.min(catNames.size() - 1, catNames.indexOf(ALL) + (mode == Item.LIVE && c.cats.size() > 1 ? 1 : 0));
        }
        if (sel < 0) sel = 0;
        catAdapter.set(cats, sel);
        currentCat = catNames.get(sel);
        catList.scrollToPosition(sel);
        showItems();
    }

    private void addCat(List<Adapters.Cat> cats, String name, int n) {
        catNames.add(name);
        cats.add(new Adapters.Cat(name, n));
    }

    private void pickCat(int i) {
        if (i < 0 || i >= catNames.size()) return;
        String n = catNames.get(i);
        if (BACK.equals(n)) {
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

    private List<Item> itemsFor(String cat) {
        List<Item> all = shown.all;
        if (RECENT.equals(cat)) {
            List<Item> out = new ArrayList<>();
            Map<String, Item> byUrl = new HashMap<>();
            for (Item it : all) byUrl.put(it.url, it);
            for (String u : store.recent()) if (byUrl.containsKey(u)) out.add(byUrl.get(u));
            return out;
        }
        if (CONTINUE.equals(cat)) {
            Set<String> prog = store.inProgress();
            List<Item> out = new ArrayList<>();
            for (Item it : all) if (prog.contains(it.url)) out.add(it);
            return out;
        }
        if (POPULAR.equals(cat) || NEW.equals(cat)) {
            List<Item> out = new ArrayList<>(all);
            if (POPULAR.equals(cat)) Collections.sort(out, (x, y) -> Float.compare(y.ratingValue(), x.ratingValue()));
            else Collections.sort(out, (x, y) -> Long.compare(y.added, x.added));
            return out.subList(0, Math.min(120, out.size()));
        }
        if (ALL.equals(cat)) return all;
        List<Item> l = shown.byCat.get(cat);
        return l != null ? l : new ArrayList<>();
    }

    private void showItems() {
        if (shown == null) return;
        String q = Item.fold(search.getText().toString().trim());
        List<Item> src = q.isEmpty() ? itemsFor(currentCat) : shown.all;   // arama tüm kategorilerde
        List<Item> out;
        if (q.isEmpty()) out = src;
        else {
            out = new ArrayList<>();
            for (Item it : src) if (it.search.contains(q)) out.add(it);
        }

        boolean posters = openShow == null && (mode == Item.VOD || mode == Item.SERIES
                || (mode == FAV && (currentCat.contains("Filmler") || currentCat.contains("Diziler"))));
        boolean ranked = q.isEmpty() && POPULAR.equals(currentCat);
        if (posters) {
            int w = itemList.getWidth() > 0 ? itemList.getWidth() : getResources().getDisplayMetrics().widthPixels / 2;
            float dp = getResources().getDisplayMetrics().density;
            int span = Math.max(3, (int) (w / (135 * dp)));
            itemList.setLayoutManager(new GridLayoutManager(this, span));
            itemAdapter.set(out, true, (int) (w / (float) span - 26 * dp), ranked);
        } else {
            itemList.setLayoutManager(new LinearLayoutManager(this));
            itemAdapter.set(out, false, 0, false);
        }
        itemList.scrollToPosition(0);
        count.setText(out.isEmpty() ? "" : out.size() + (posters ? (mode == Item.SERIES ? " dizi" : " film") : openShow != null ? " bölüm" : " kanal"));
        if (out.isEmpty()) setStatus(q.isEmpty() ? "Bu kategoride içerik yok." : "\"" + search.getText() + "\" için sonuç yok.");
        else setStatus(null);
    }

    private void setStatus(String s) {
        status.setText(s);
        status.setVisibility(s == null ? View.GONE : View.VISIBLE);
    }

    private void focusFirstItem() {
        itemList.post(() -> {
            View first = itemList.getLayoutManager() != null ? itemList.getLayoutManager().findViewByPosition(0) : null;
            if (first != null) first.requestFocus();
        });
    }

    private void openItem(int pos) {
        List<Item> items = itemAdapter.items();
        if (pos >= items.size()) return;
        Item it = items.get(pos);
        if (it.kind == Item.SERIES) {
            openSeries(it);
            return;
        }
        // canlı: önce önizle, ikinci OK tam ekran (ayarlardan değiştirilebilir)
        if (it.kind == Item.LIVE && mode == Item.LIVE && !store.getBool(Store.DIRECT) && previewing != it) {
            startPreview(it);
            return;
        }
        Session.list = new ArrayList<>(items);
        Session.index = pos;
        Session.title = openShow != null ? openShow.name : currentCat;
        if (it.kind == Item.VOD) {
            startActivity(new Intent(this, DetailActivity.class));
            return;
        }
        stopPreview();   // hesap tek bağlantıya izin veriyorsa tam ekran açılabilsin
        startActivity(new Intent(this, PlayerActivity.class));
    }

    private void openSeries(Item show) {
        final int token = ++loadToken;
        setStatus(show.name + " bölümleri yükleniyor...");
        itemAdapter.set(new ArrayList<>(), false, 0, false);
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
        setMode(mode);
    }

    // ------------------------------------------------------------------ önizleme ve yayın akışı

    private void itemFocused(int pos) {
        if (mode != Item.LIVE || pos >= itemAdapter.items().size()) return;
        focused = itemAdapter.items().get(pos);
        if (previewing == null) {   // önizleme oynamıyorsa panel odaktaki kanalı gösterir
            if (pendingEpg != null) ui.removeCallbacks(pendingEpg);
            final Item it = focused;
            pendingEpg = () -> showPreviewInfo(it);
            ui.postDelayed(pendingEpg, 350);
        }
    }

    private void clearPreviewInfo() {
        pvName.setText("");
        pvNow.setText("Bir kanal seçin");
        pvNowTime.setText("");
        pvNext.setText("");
        pvProgress.setVisibility(View.INVISIBLE);
        pvNowLabel.setVisibility(View.INVISIBLE);
        pvLogo.setImageDrawable(null);
    }

    private void showPreviewInfo(Item ch) {
        pvName.setText(ch.name);
        Images.load(pvLogo, ch.logo, 280);
        pvNow.setText("Yayın akışı yükleniyor...");
        pvNowTime.setText("");
        pvNext.setText("");
        pvProgress.setVisibility(View.INVISIBLE);
        pvNowLabel.setVisibility(View.INVISIBLE);
        repo.shortEpg(ch, new Repo.Cb<List<Repo.Prog>>() {
            @Override
            public void ok(List<Repo.Prog> l) {
                if (!sameChannelShown(ch)) return;
                if (l.isEmpty()) {
                    pvNow.setText("Yayın akışı bilgisi yok");
                    return;
                }
                Repo.Prog now = l.get(0);
                pvNowLabel.setVisibility(View.VISIBLE);
                pvNow.setText(now.title);
                pvNowTime.setText(now.time());
                pvProgress.setProgress(now.progress());
                pvProgress.setVisibility(View.VISIBLE);
                StringBuilder next = new StringBuilder();
                for (int i = 1; i < l.size() && i <= 2; i++) {
                    if (next.length() > 0) next.append('\n');
                    next.append(android.text.format.DateFormat.format("HH:mm", l.get(i).start)).append("  ").append(l.get(i).title);
                }
                pvNext.setText(next.length() > 0 ? "Sıradaki\n" + next : "");
            }

            @Override
            public void fail(String m) {
                if (sameChannelShown(ch)) pvNow.setText("Yayın akışı alınamadı");
            }
        });
    }

    private boolean sameChannelShown(Item ch) {
        return ch == (previewing != null ? previewing : focused) && mode == Item.LIVE;
    }

    private void startPreview(Item ch) {
        if (previewPlayer == null) {
            previewPlayer = PlayerFactory.create(this, store, true);
            pvPlayer.setPlayer(previewPlayer);
        }
        previewing = ch;
        showPreviewInfo(ch);
        pvPlayer.setVisibility(View.VISIBLE);
        previewPlayer.setMediaItem(PlayerFactory.mediaItem(PlayerFactory.liveUrl(store, ch.url), true));
        previewPlayer.prepare();
        previewPlayer.setPlayWhenReady(true);
        store.addRecent(ch.url);
        itemAdapter.setPlaying(ch.url);
    }

    private void stopPreview() {
        previewing = null;
        itemAdapter.setPlaying(null);
        if (previewPlayer != null) {
            previewPlayer.release();
            previewPlayer = null;
            pvPlayer.setPlayer(null);
        }
        pvPlayer.setVisibility(View.INVISIBLE);
    }

    private void showDayEpg(Item ch) {
        Toast.makeText(this, "Yayın akışı yükleniyor...", Toast.LENGTH_SHORT).show();
        repo.dayEpg(ch, new Repo.Cb<List<Repo.Prog>>() {
            @Override
            public void ok(List<Repo.Prog> l) {
                String[] rows = new String[l.size()];
                int now = 0;
                for (int i = 0; i < l.size(); i++) {
                    Repo.Prog p = l.get(i);
                    if (p.isNow()) now = i;
                    rows[i] = (p.isNow() ? "▶ " : "    ") + android.text.format.DateFormat.format("HH:mm", p.start) + "   " + p.title;
                }
                AlertDialog d = new AlertDialog.Builder(MainActivity.this, DIALOG_THEME)
                        .setTitle(ch.name + " · Yayın akışı")
                        .setItems(rows, (dlg, which) -> {
                            Repo.Prog p = l.get(which);
                            if (!p.desc.isEmpty()) {
                                new AlertDialog.Builder(MainActivity.this, DIALOG_THEME)
                                        .setTitle(p.title).setMessage(p.time() + "\n\n" + p.desc)
                                        .setPositiveButton("Tamam", null).show();
                            }
                        })
                        .setNegativeButton("Kapat", null)
                        .create();
                d.show();
                final int sel = now;
                d.getListView().post(() -> d.getListView().setSelection(sel));
            }

            @Override
            public void fail(String m) {
                Toast.makeText(MainActivity.this, m, Toast.LENGTH_LONG).show();
            }
        });
    }

    // ------------------------------------------------------------------ menüler

    // Kumandada OK'e uzun basınca menü, tuş bırakılınca açılır (basılıyken açılan pencere odağı alamayabiliyor)
    private boolean okHeld;
    private int pendingMenu = -1;

    @Override
    public boolean dispatchKeyEvent(KeyEvent e) {
        if (Remote.isOk(e.getKeyCode())) {
            View f = getCurrentFocus();
            boolean onItem = f != null && f.getParent() == itemList;
            if (e.getAction() == KeyEvent.ACTION_DOWN) {
                if (e.getRepeatCount() == 0) {
                    okHeld = true;
                    pendingMenu = -1;
                } else {
                    // tuş basılı tutuluyor: uzun basma (kumandalar tekrar olayı gönderir)
                    if (onItem && pendingMenu < 0) pendingMenu = itemList.getChildAdapterPosition(f);
                    return true;
                }
            } else if (e.getAction() == KeyEvent.ACTION_UP) {
                okHeld = false;
                if (pendingMenu >= 0) {
                    int p = pendingMenu;
                    pendingMenu = -1;
                    if (f != null) f.setPressed(false);   // tıklama sayılmasın
                    itemMenu(p);
                    return true;
                }
            }
        }
        return super.dispatchKeyEvent(e);
    }

    private void onItemLong(int pos) {
        if (okHeld) pendingMenu = pos;   // kumanda: tuş bırakılınca aç
        else itemMenu(pos);              // dokunmatik: hemen aç
    }

    /** Menü tuşu / uzun basma: favori, yayın akışı, tam ekran. */
    private void itemMenu(int pos) {
        List<Item> items = itemAdapter.items();
        if (pos >= items.size()) return;
        Item it = items.get(pos);
        boolean fav = store.isFav(it);
        List<String> opts = new ArrayList<>();
        final List<Runnable> acts = new ArrayList<>();
        opts.add(fav ? "★  Favorilerden çıkar" : "☆  Favorilere ekle");
        acts.add(() -> toggleFav(pos));
        if (it.kind == Item.LIVE && repo != null) {
            opts.add("📋  Yayın akışı");
            acts.add(() -> showDayEpg(it));
            opts.add("⛶  Tam ekran izle");
            acts.add(() -> {
                previewing = it;
                openItem(pos);
            });
        }
        new AlertDialog.Builder(this, DIALOG_THEME)
                .setTitle(it.name)
                .setItems(opts.toArray(new String[0]), (d, w) -> acts.get(w).run())
                .show();
    }

    private void toggleFav(int pos) {
        List<Item> items = itemAdapter.items();
        if (pos >= items.size()) return;
        boolean added = store.toggleFav(items.get(pos));
        Toast.makeText(this, added ? "★ Favorilere eklendi" : "Favorilerden çıkarıldı", Toast.LENGTH_SHORT).show();
        if (mode == FAV) setMode(FAV);
        else itemAdapter.notifyItemChanged(pos);
    }

    private void accountDialog() {
        final List<Store.Account> accs = store.accounts();
        Store.Account active = store.account();
        String[] rows = new String[accs.size() + 1];
        for (int i = 0; i < accs.size(); i++) {
            rows[i] = (active != null && accs.get(i).id.equals(active.id) ? "✓  " : "     ") + accs.get(i).label();
        }
        rows[accs.size()] = "➕  Yeni hesap ekle";
        new AlertDialog.Builder(this, DIALOG_THEME)
                .setTitle("Hesap seç")
                .setItems(rows, (d, w) -> {
                    if (w == accs.size()) startActivity(new Intent(this, SetupActivity.class));
                    else {
                        store.setActive(accs.get(w).id);
                        onResume();
                    }
                })
                .show();
    }

    @Override
    public boolean onKeyDown(int keyCode, KeyEvent e) {
        View f = getCurrentFocus();
        boolean onItem = f != null && f.getParent() == itemList;
        if ((keyCode == KeyEvent.KEYCODE_MENU || keyCode == KeyEvent.KEYCODE_INFO || keyCode == KeyEvent.KEYCODE_GUIDE
                || keyCode == KeyEvent.KEYCODE_PROG_RED || keyCode == KeyEvent.KEYCODE_BOOKMARK) && onItem) {
            itemMenu(itemList.getChildAdapterPosition(f));
            return true;
        }
        if (keyCode == KeyEvent.KEYCODE_BACK) {
            if (previewing != null) {
                stopPreview();
                if (focused != null) showPreviewInfo(focused);
                return true;
            }
            if (openShow != null) {
                closeShow();
                return true;
            }
            if (search.length() > 0) {
                search.setText("");
                return true;
            }
            if (onItem) {   // içerikten geri: kategorilere dön
                catList.requestFocus();
                return true;
            }
        }
        return super.onKeyDown(keyCode, e);
    }
}
