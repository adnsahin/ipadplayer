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
import android.widget.LinearLayout;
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
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Gözatma ekranı: üstte Ev / Canlı TV / Filmler / Diziler sekmeleri ve arama.
 * Canlı TV: kategoriler | kanallar | önizleme + yayın akışı. Filmler/Diziler: kategoriler | sıralanabilir afişler.
 */
public class MainActivity extends Activity {
    static final int DIALOG_THEME = android.R.style.Theme_Material_Dialog_Alert;
    private static final String ALL = "Tümü", RECENT = "Son izlenenler", FAVS = "Favoriler", CONTINUE = "İzlemeye devam et";
    private static final String[] VOD_SORTS = {"Numaraya göre", "Eklenenlere göre", "Puana göre", "A-Z sırala", "Z-A sırala"};
    /** Bu oturumda PIN ile açılan kategoriler (uygulama kapanınca yeniden sorulur). */
    static final Set<String> UNLOCKED = new HashSet<>();

    private Store store;
    private Repo repo;
    private String stamp = "", dataStamp = "";

    private int mode = Item.LIVE;
    private static final Map<String, Repo.Catalog> CATALOGS = new HashMap<>();   // hesap+bölüm -> katalog
    private Repo.Catalog shown;
    private final List<String> catNames = new ArrayList<>();
    private final Map<Integer, String> lastCat = new HashMap<>();
    private String currentCat = ALL;
    private int loadToken;

    private TextView status, count, sortBtn;
    private View vodHeader;
    private EditText search;
    private RecyclerView catList, itemList;
    private Adapters.CatAdapter catAdapter;
    private Adapters.ItemAdapter itemAdapter;
    private TextView[] tabs;

    // önizleme paneli (Canlı TV)
    private View preview;
    private PlayerView pvPlayer;
    private ImageView pvLogo;
    private TextView pvName, pvNow, pvNext, btnFav;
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
        mode = getIntent().getIntExtra("mode", Item.LIVE);

        status = findViewById(R.id.status);
        count = findViewById(R.id.count);
        sortBtn = findViewById(R.id.sortBtn);
        vodHeader = findViewById(R.id.vodHeader);
        search = findViewById(R.id.search);
        catList = findViewById(R.id.catList);
        itemList = findViewById(R.id.itemList);
        preview = findViewById(R.id.preview);
        pvPlayer = findViewById(R.id.pvPlayer);
        pvLogo = findViewById(R.id.pvLogo);
        pvName = findViewById(R.id.pvName);
        pvNow = findViewById(R.id.pvNow);
        pvNext = findViewById(R.id.pvNext);
        pvProgress = findViewById(R.id.pvProgress);
        btnFav = findViewById(R.id.btnFav);

        tabs = new TextView[]{findViewById(R.id.tabLive), findViewById(R.id.tabVod), findViewById(R.id.tabSeries)};
        findViewById(R.id.tabHome).setOnClickListener(v -> finish());
        tabs[0].setOnClickListener(v -> switchTab(Item.LIVE));
        tabs[1].setOnClickListener(v -> switchTab(Item.VOD));
        tabs[2].setOnClickListener(v -> switchTab(Item.SERIES));
        sortBtn.setOnClickListener(v -> sortDialog());

        findViewById(R.id.btnCatchup).setOnClickListener(v -> {
            Item ch = previewing != null ? previewing : focused;
            if (ch == null) return;
            if (ch.archive <= 0) Toast.makeText(this, "Bu kanalda geriye dönük izleme yok.", Toast.LENGTH_SHORT).show();
            else Dialogs.guide(this, repo, ch, true);
        });
        btnFav.setOnClickListener(v -> {
            Item ch = previewing != null ? previewing : focused;
            if (ch == null) return;
            boolean added = store.toggleFav(ch);
            Toast.makeText(this, added ? "★ Favorilere eklendi" : "Favorilerden çıkarıldı", Toast.LENGTH_SHORT).show();
            updateFavButton(ch);
            itemAdapter.refresh();
        });
        findViewById(R.id.btnGuide).setOnClickListener(v -> {
            Item ch = previewing != null ? previewing : focused;
            if (ch != null) Dialogs.guide(this, repo, ch, false);
        });

        catList.setLayoutManager(new LinearLayoutManager(this));
        catAdapter = new Adapters.CatAdapter(
                i -> {   // odak değişince kısa bir gecikmeyle içerik güncellenir
                    if (pendingCat != null) ui.removeCallbacks(pendingCat);
                    pendingCat = () -> pickCat(i, false);
                    ui.postDelayed(pendingCat, 300);
                },
                i -> {
                    if (pendingCat != null) ui.removeCallbacks(pendingCat);
                    pickCat(i, true);
                });
        catList.setAdapter(catAdapter);

        itemAdapter = new Adapters.ItemAdapter(store, this::openItem, this::onItemLong, this::itemFocused);
        itemList.setAdapter(itemAdapter);
        itemList.setItemAnimator(null);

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
            finish();
            return;
        }
        // veri değişti (hesap, yayın biçimi, yenileme) -> listeler yeniden yüklenir
        String data = acc.id + acc.server + acc.user + acc.pass + acc.m3u + store.getBool(Store.LIVE_HLS) + store.getInt("reload", 0);
        // görünüm değişti (sıralama, gizli/kilitli kategoriler) -> yalnızca yeniden çizilir
        StringBuilder view = new StringBuilder(data).append(store.getInt(Store.LIVE_SORT, 0));
        for (int m = 0; m < 3; m++) view.append(store.hidden(m)).append(store.locked(m));
        if (!data.equals(dataStamp)) {
            if (!dataStamp.isEmpty() || store.getInt("reload", 0) != lastReload) CATALOGS.clear();
            lastReload = store.getInt("reload", 0);
            dataStamp = data;
            stamp = view.toString();
            repo = new Repo(this, acc);
            setMode(mode);
            catList.post(() -> catList.requestFocus());
        } else if (!view.toString().equals(stamp)) {
            stamp = view.toString();
            setMode(mode);
        } else if (shown != null) {
            itemAdapter.refresh();   // favori/izleme durumları güncellensin (odak korunur)
            itemList.post(this::restoreItemFocus);
            if (CONTINUE.equals(currentCat) || RECENT.equals(currentCat) || FAVS.equals(currentCat)) showCatalog(shown);
        }
    }

    private static int lastReload = -1;

    @Override
    protected void onStop() {
        super.onStop();
        stopPreview();
    }

    // ------------------------------------------------------------------ sekmeler

    private void switchTab(int m) {
        if (m != mode) setMode(m);
        focusCategory();
    }

    /** Odağı seçili kategoriye taşı (liste henüz çizilmediyse çizilince). */
    private void focusCategory() {
        catList.postDelayed(() -> {
            int sel = Math.max(0, catNames.indexOf(currentCat));
            catList.scrollToPosition(sel);
            catList.post(() -> {
                View v = catList.getLayoutManager() != null ? catList.getLayoutManager().findViewByPosition(sel) : null;
                if (v != null) v.requestFocus();
                else catList.requestFocus();
            });
        }, 150);
    }

    /** Oynatıcıdan dönünce son odaklanan kanala/afişe dön. */
    private int lastFocusPos = -1;

    private void restoreItemFocus() {
        if (lastFocusPos < 0 || lastFocusPos >= itemAdapter.getItemCount()) return;
        View cur = getCurrentFocus();
        if (cur != null && (cur.getParent() == itemList || cur.getParent() == catList)) return;
        final int p = lastFocusPos;
        itemList.scrollToPosition(p);
        itemList.post(() -> {
            View v = itemList.getLayoutManager() != null ? itemList.getLayoutManager().findViewByPosition(p) : null;
            if (v != null) v.requestFocus();
        });
    }

    private void setMode(int m) {
        mode = m;
        stopPreview();
        clearPreviewInfo();
        search.setText("");
        for (int i = 0; i < 3; i++) {
            boolean on = i == m;
            tabs[i].setTextColor(androidx.core.content.ContextCompat.getColor(this, on ? R.color.accent : R.color.text));
        }
        boolean live = m == Item.LIVE;
        preview.setVisibility(live ? View.VISIBLE : View.GONE);
        vodHeader.setVisibility(live ? View.GONE : View.VISIBLE);
        // canlıda kanal listesi sabit genişlikte (sağda önizleme), filmlerde afişler tüm alanı kaplar
        LinearLayout.LayoutParams lp = (LinearLayout.LayoutParams) itemList.getLayoutParams();
        float dp = getResources().getDisplayMetrics().density;
        lp.width = live ? (int) (330 * dp) : 0;
        lp.weight = live ? 0 : 1;
        itemList.setLayoutParams(lp);
        sortBtn.setText(VOD_SORTS[store.getInt(Store.VOD_SORT, 1)] + "  ▾");

        Repo.Catalog c = CATALOGS.get(key(m));
        if (c != null) showCatalog(c);
        else load(m);
    }

    private String key(int m) {
        Store.Account a = store.account();
        return (a != null ? a.id : "") + "/" + m;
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
                CATALOGS.put(key(m), c);
                if (token == loadToken && mode == m) showCatalog(c);
            }

            @Override
            public void fail(String msg) {
                if (token == loadToken && mode == m) setStatus(msg + "\n\nTekrar denemek için sekmeyi yeniden seçin.");
            }
        });
    }

    // ------------------------------------------------------------------ kategoriler

    private void showCatalog(Repo.Catalog c) {
        shown = c;
        catNames.clear();
        List<Adapters.Cat> cats = new ArrayList<>();
        Set<String> hidden = store.hidden(mode), locked = store.locked(mode);
        if (mode == Item.LIVE) addCat(cats, RECENT, recentItems().size());
        if (mode == Item.VOD) addCat(cats, CONTINUE, continueItems().size());
        addCat(cats, ALL, c.all.size());
        addCat(cats, FAVS, favItems().size());
        for (String n : c.cats) {
            List<Item> l = c.byCat.get(n);
            if (l == null || hidden.contains(n)) continue;
            catNames.add(n);
            cats.add(new Adapters.Cat((locked.contains(n) && !UNLOCKED.contains(mode + n) ? "🔒  " : "") + n, l.size()));
        }
        String want = lastCat.get(mode);
        int sel = want != null ? catNames.indexOf(want) : -1;
        if (sel < 0) sel = catNames.indexOf(ALL);
        if (sel < 0) sel = 0;
        // kilitli kategori ilk açılışta seçili gelmesin
        if (isLocked(catNames.get(sel))) sel = catNames.indexOf(ALL);
        catAdapter.set(cats, sel);
        currentCat = catNames.get(sel);
        catList.scrollToPosition(sel);
        showItems();
    }

    private void addCat(List<Adapters.Cat> cats, String name, int n) {
        catNames.add(name);
        cats.add(new Adapters.Cat(name, n));
    }

    private boolean isLocked(String cat) {
        return store.locked(mode).contains(cat) && !UNLOCKED.contains(mode + cat);
    }

    private void pickCat(int i, boolean clicked) {
        if (i < 0 || i >= catNames.size()) return;
        String n = catNames.get(i);
        if (isLocked(n)) {
            if (!clicked) return;   // kilitli kategori yalnızca OK ile, PIN sorularak açılır
            Dialogs.pin(this, store, "🔒  " + n, () -> {
                UNLOCKED.add(mode + n);
                showCatalog(shown);
                int idx = catNames.indexOf(n);
                if (idx >= 0) pickCat(idx, true);
            });
            return;
        }
        if (!n.equals(currentCat)) {
            currentCat = n;
            lastCat.put(mode, n);
            catAdapter.select(i);
            if (search.length() > 0) search.setText("");
            showItems();
        }
        if (clicked) focusFirstItem();
    }

    // ------------------------------------------------------------------ içerik

    private List<Item> recentItems() {
        List<Item> out = new ArrayList<>();
        if (shown == null) return out;
        Map<String, Item> byUrl = new HashMap<>();
        for (Item it : shown.all) byUrl.put(it.url, it);
        for (String u : store.recent()) if (byUrl.containsKey(u)) out.add(byUrl.get(u));
        return out;
    }

    private List<Item> continueItems() {
        List<Item> out = new ArrayList<>();
        if (shown == null) return out;
        Set<String> prog = store.inProgress();
        for (Item it : shown.all) if (prog.contains(it.url)) out.add(it);
        return out;
    }

    private List<Item> favItems() {
        List<Item> out = new ArrayList<>();
        for (Item f : store.favs()) if (f.kind == mode) out.add(f);
        return out;
    }

    private List<Item> itemsFor(String cat) {
        if (RECENT.equals(cat)) return recentItems();
        if (CONTINUE.equals(cat)) return continueItems();
        if (FAVS.equals(cat)) return favItems();
        if (ALL.equals(cat)) {
            // "Tümü" içinde gizli ve kilitli kategoriler görünmez
            Set<String> skip = new HashSet<>(store.hidden(mode));
            for (String l : store.locked(mode)) if (!UNLOCKED.contains(mode + l)) skip.add(l);
            if (skip.isEmpty()) return shown.all;
            List<Item> out = new ArrayList<>();
            for (Item it : shown.all) if (!skip.contains(it.group)) out.add(it);
            return out;
        }
        List<Item> l = shown.byCat.get(cat);
        return l != null ? l : new ArrayList<>();
    }

    private void sorted(List<Item> l) {
        if (mode == Item.LIVE) {
            int s = store.getInt(Store.LIVE_SORT, 0);
            if (s == 1) Collections.sort(l, (x, y) -> x.search.compareTo(y.search));
            else if (s == 2) Collections.sort(l, (x, y) -> y.search.compareTo(x.search));
            return;
        }
        switch (store.getInt(Store.VOD_SORT, 1)) {
            case 0: Collections.sort(l, (x, y) -> Integer.compare(x.num, y.num)); break;
            case 1: Collections.sort(l, (x, y) -> Long.compare(y.added, x.added)); break;
            case 2: Collections.sort(l, (x, y) -> Float.compare(y.ratingValue(), x.ratingValue())); break;
            case 3: Collections.sort(l, (x, y) -> x.search.compareTo(y.search)); break;
            default: Collections.sort(l, (x, y) -> y.search.compareTo(x.search)); break;
        }
    }

    private void showItems() {
        if (shown == null) return;
        String q = Item.fold(search.getText().toString().trim());
        List<Item> out = new ArrayList<>();
        if (q.isEmpty()) out.addAll(itemsFor(currentCat));
        else for (Item it : itemsFor(ALL)) if (it.search.contains(q)) out.add(it);   // arama tüm kategorilerde
        boolean keepOrder = RECENT.equals(currentCat) || CONTINUE.equals(currentCat);
        if (!keepOrder) sorted(out);

        boolean posters = mode != Item.LIVE;
        itemAdapter.setShowGroup(!q.isEmpty() || ALL.equals(currentCat) || FAVS.equals(currentCat) || RECENT.equals(currentCat));
        if (posters) {
            int w = itemList.getWidth() > 0 ? itemList.getWidth() : (int) (getResources().getDisplayMetrics().widthPixels * 0.7f);
            float dp = getResources().getDisplayMetrics().density;
            int span = Math.max(4, (int) (w / (128 * dp)));
            itemList.setLayoutManager(new GridLayoutManager(this, span));
            itemAdapter.set(out, true, (int) (w / (float) span - 22 * dp), false);
        } else {
            itemList.setLayoutManager(new LinearLayoutManager(this));
            itemAdapter.set(out, false, 0, false);
        }
        itemList.scrollToPosition(0);
        count.setText((q.isEmpty() ? currentCat : "Arama") + " (" + out.size() + ")");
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

    private void sortDialog() {
        new AlertDialog.Builder(this, DIALOG_THEME)
                .setTitle("Sırala")
                .setSingleChoiceItems(VOD_SORTS, store.getInt(Store.VOD_SORT, 1), (d, w) -> {
                    store.setInt(Store.VOD_SORT, w);
                    sortBtn.setText(VOD_SORTS[w] + "  ▾");
                    d.dismiss();
                    showItems();
                })
                .show();
    }

    private void openItem(int pos) {
        List<Item> items = itemAdapter.items();
        if (pos >= items.size()) return;
        Item it = items.get(pos);
        if (it.kind == Item.LIVE && !store.getBool(Store.DIRECT) && previewing != it) {
            startPreview(it);   // önce önizle, ikinci OK tam ekran
            return;
        }
        Session.list = new ArrayList<>(items);
        Session.index = pos;
        Session.title = search.length() > 0 ? "Arama" : currentCat;
        if (it.kind == Item.VOD || it.kind == Item.SERIES) {
            startActivity(new Intent(this, DetailActivity.class));
            return;
        }
        stopPreview();   // hesap tek bağlantıya izin veriyorsa tam ekran açılabilsin
        startActivity(new Intent(this, PlayerActivity.class));
    }

    // ------------------------------------------------------------------ önizleme ve yayın akışı

    private void itemFocused(int pos) {
        lastFocusPos = pos;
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
        pvNow.setText("");
        pvNext.setText("Bir kanal seçin");
        pvProgress.setVisibility(View.INVISIBLE);
        pvLogo.setImageDrawable(null);
    }

    private void updateFavButton(Item ch) {
        btnFav.setText(store.isFav(ch) ? "Favorilerden çıkar" : "Favorilere ekle");
    }

    private void showPreviewInfo(Item ch) {
        pvName.setText(ch.name);
        Images.load(pvLogo, ch.logo, 300);
        pvNow.setText("");
        pvNext.setText("Yayın akışı yükleniyor...");
        pvProgress.setVisibility(View.INVISIBLE);
        updateFavButton(ch);
        repo.shortEpg(ch, new Repo.Cb<List<Repo.Prog>>() {
            @Override
            public void ok(List<Repo.Prog> l) {
                if (!sameChannelShown(ch)) return;
                if (l.isEmpty()) {
                    pvNext.setText("Yayın akışı bilgisi yok");
                    return;
                }
                Repo.Prog now = l.get(0);
                pvNow.setText(now.time().replace(" – ", " ~ ") + "   " + now.title);
                pvProgress.setProgress(now.progress());
                pvProgress.setVisibility(View.VISIBLE);
                StringBuilder next = new StringBuilder();
                for (int i = 1; i < l.size() && i <= 3; i++) {
                    if (next.length() > 0) next.append('\n');
                    next.append(l.get(i).time().replace(" – ", " ~ ")).append("   ").append(l.get(i).title);
                }
                pvNext.setText(next);
            }

            @Override
            public void fail(String m) {
                if (sameChannelShown(ch)) pvNext.setText("Yayın akışı alınamadı");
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
        if (itemAdapter != null) itemAdapter.setPlaying(null);
        if (previewPlayer != null) {
            previewPlayer.release();
            previewPlayer = null;
            pvPlayer.setPlayer(null);
        }
        pvPlayer.setVisibility(View.INVISIBLE);
    }

    // ------------------------------------------------------------------ menü ve tuşlar

    // OK'e uzun basınca menü, tuş bırakılınca açılır (basılıyken açılan pencere odağı alamayabiliyor)
    private boolean okHeld;
    private int pendingMenu = -1;

    private boolean inTopBar(View f) {
        if (f == null) return false;
        if (f == search || f.getId() == R.id.tabHome) return true;
        for (TextView t : tabs) if (f == t) return true;
        return false;
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent e) {
        View cur = getCurrentFocus();
        if (e.getAction() == KeyEvent.ACTION_DOWN) {
            int k = e.getKeyCode();
            // üst çubuktan aşağı: seçili kategoriye
            if (k == KeyEvent.KEYCODE_DPAD_DOWN && inTopBar(cur) && cur != search) {
                focusCategory();
                return true;
            }
            // kategorilerden sağa: doğrudan kanal/afiş listesine (sıralama düğmesine değil)
            if (k == KeyEvent.KEYCODE_DPAD_RIGHT && cur != null && cur.getParent() == catList && itemAdapter.getItemCount() > 0) {
                RecyclerView.LayoutManager lm = itemList.getLayoutManager();
                View target = null;
                if (lm instanceof LinearLayoutManager) {
                    int first = ((LinearLayoutManager) lm).findFirstCompletelyVisibleItemPosition();
                    if (first < 0) first = ((LinearLayoutManager) lm).findFirstVisibleItemPosition();
                    if (first >= 0) target = lm.findViewByPosition(first);
                }
                if (target != null) {
                    target.requestFocus();
                    return true;
                }
            }
            // listenin en üstünden yukarı: o anki sekmeye
            if (k == KeyEvent.KEYCODE_DPAD_UP && cur != null && (cur.getParent() == catList || cur.getParent() == itemList)) {
                View next = cur.focusSearch(View.FOCUS_UP);
                if (next == null || next.getParent() != cur.getParent()) {
                    // filmlerde afişlerin üstünde sıralama düğmesi var
                    if (cur.getParent() == itemList && vodHeader.getVisibility() == View.VISIBLE) sortBtn.requestFocus();
                    else tabs[mode].requestFocus();
                    return true;
                }
            }
            if (k == KeyEvent.KEYCODE_DPAD_UP && cur == sortBtn) {
                tabs[mode].requestFocus();
                return true;
            }
            if (k == KeyEvent.KEYCODE_DPAD_DOWN && cur == sortBtn && itemAdapter.getItemCount() > 0) {
                View first = itemList.getLayoutManager() != null ? itemList.getLayoutManager().findViewByPosition(
                        ((LinearLayoutManager) itemList.getLayoutManager()).findFirstVisibleItemPosition()) : null;
                if (first != null) {
                    first.requestFocus();
                    return true;
                }
            }
        }
        if (Remote.isOk(e.getKeyCode())) {
            View f = getCurrentFocus();
            boolean onItem = f != null && f.getParent() == itemList;
            if (e.getAction() == KeyEvent.ACTION_DOWN) {
                if (e.getRepeatCount() == 0) {
                    okHeld = true;
                    pendingMenu = -1;
                } else {
                    if (onItem && pendingMenu < 0) pendingMenu = itemList.getChildAdapterPosition(f);
                    return true;
                }
            } else if (e.getAction() == KeyEvent.ACTION_UP) {
                okHeld = false;
                if (pendingMenu >= 0) {
                    int p = pendingMenu;
                    pendingMenu = -1;
                    if (f != null) f.setPressed(false);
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

    private void itemMenu(int pos) {
        List<Item> items = itemAdapter.items();
        if (pos >= items.size()) return;
        Item it = items.get(pos);
        List<String> opts = new ArrayList<>();
        final List<Runnable> acts = new ArrayList<>();
        opts.add(store.isFav(it) ? "★  Favorilerden çıkar" : "☆  Favorilere ekle");
        acts.add(() -> {
            boolean added = store.toggleFav(it);
            Toast.makeText(this, added ? "★ Favorilere eklendi" : "Favorilerden çıkarıldı", Toast.LENGTH_SHORT).show();
            if (FAVS.equals(currentCat)) showCatalog(shown);
            else itemAdapter.notifyItemChanged(pos);
        });
        if (it.kind == Item.LIVE) {
            opts.add("📋  Yayın akışı");
            acts.add(() -> Dialogs.guide(this, repo, it, false));
            if (it.archive > 0) {
                opts.add("⏪  Geriye dönük izle");
                acts.add(() -> Dialogs.guide(this, repo, it, true));
            }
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

    @Override
    public boolean onKeyDown(int keyCode, KeyEvent e) {
        View f = getCurrentFocus();
        boolean onItem = f != null && f.getParent() == itemList;
        if ((keyCode == KeyEvent.KEYCODE_MENU || keyCode == KeyEvent.KEYCODE_INFO || keyCode == KeyEvent.KEYCODE_PROG_RED
                || keyCode == KeyEvent.KEYCODE_BOOKMARK) && onItem) {
            itemMenu(itemList.getChildAdapterPosition(f));
            return true;
        }
        if (keyCode == KeyEvent.KEYCODE_GUIDE && onItem && mode == Item.LIVE) {
            Dialogs.guide(this, repo, itemAdapter.items().get(itemList.getChildAdapterPosition(f)), false);
            return true;
        }
        if (keyCode == KeyEvent.KEYCODE_BACK) {
            if (previewing != null) {
                stopPreview();
                if (focused != null) showPreviewInfo(focused);
                return true;
            }
            if (search.length() > 0) {
                search.setText("");
                return true;
            }
            if (onItem) {   // içerikten geri: kategorilere dön
                focusCategory();
                return true;
            }
            if (f != null && f.getParent() == catList) {   // kategorilerden geri: sekmelere
                tabs[mode].requestFocus();
                return true;
            }
        }
        return super.onKeyDown(keyCode, e);
    }
}
