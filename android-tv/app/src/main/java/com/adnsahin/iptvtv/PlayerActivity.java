package com.adnsahin.iptvtv;

import android.app.Activity;
import android.app.AlertDialog;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.KeyEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.ImageView;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.media3.common.C;
import androidx.media3.common.PlaybackException;
import androidx.media3.common.Player;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.ui.AspectRatioFrameLayout;
import androidx.media3.ui.PlayerView;
import androidx.media3.ui.TrackSelectionDialogBuilder;

import java.util.ArrayList;
import java.util.List;

/**
 * Tam ekran oynatıcı.
 * Canlı: yukarı/aşağı (veya CH+/CH-) kanal değiştirir, rakam tuşlarıyla kanal numarası girilir, OK bilgi gösterir.
 * Film/bölüm: oynatıcı kontrolleri, kaldığı yerden devam, bölüm bitince sıradaki.
 * Menü tuşu: ses dili, altyazı, görüntü oranı, yayın akışı.
 */
public class PlayerActivity extends Activity {
    private static final int MAX_RETRY = 10;
    private static final int[] RESIZE = {AspectRatioFrameLayout.RESIZE_MODE_FIT,
            AspectRatioFrameLayout.RESIZE_MODE_FILL, AspectRatioFrameLayout.RESIZE_MODE_ZOOM};
    private static final String[] ASPECT = {"Sığdır", "Ekranı doldur", "Yakınlaştır"};

    private ExoPlayer player;
    private PlayerView view;
    private Store store;
    private Repo repo;
    private List<Item> list;
    private int index;
    private Item current;

    private View banner;
    private TextView bannerNum, bannerName, bannerSub, bannerNow, bannerNext, bannerRes, message;
    private View bannerEpg;
    private ProgressBar bannerProgress;
    private ImageView bannerLogo;

    private final Handler ui = new Handler(Looper.getMainLooper());
    private int retries;
    private boolean everPlayed, triedOther;
    private long readySince;
    private final StringBuilder digits = new StringBuilder();
    private boolean okLong, okDown;
    private View zap;
    private TextView zapTitle;
    private androidx.recyclerview.widget.RecyclerView zapList;
    private Adapters.ItemAdapter zapAdapter;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        setContentView(R.layout.activity_player);
        store = new Store(this);
        Store.Account acc = store.account();
        if (acc != null) repo = new Repo(this, acc);
        list = Session.list;
        index = Session.index;
        if (list == null || list.isEmpty()) {
            finish();
            return;
        }

        view = findViewById(R.id.playerView);
        banner = findViewById(R.id.banner);
        bannerNum = findViewById(R.id.bannerNum);
        bannerName = findViewById(R.id.bannerName);
        bannerSub = findViewById(R.id.bannerSub);
        bannerEpg = findViewById(R.id.bannerEpg);
        bannerNow = findViewById(R.id.bannerNow);
        bannerNext = findViewById(R.id.bannerNext);
        bannerRes = findViewById(R.id.bannerRes);
        bannerProgress = findViewById(R.id.bannerProgress);
        bannerLogo = findViewById(R.id.bannerLogo);
        message = findViewById(R.id.message);
        zap = findViewById(R.id.zap);
        zapTitle = findViewById(R.id.zapTitle);
        zapList = findViewById(R.id.zapList);
        zapList.setLayoutManager(new androidx.recyclerview.widget.LinearLayoutManager(this));
        zapList.setItemAnimator(null);
        zapAdapter = new Adapters.ItemAdapter(store, pos -> {
            hideZap();
            if (pos != index) play(pos);
        }, pos -> { }, pos -> { });
        zapList.setAdapter(zapAdapter);

        player = PlayerFactory.create(this, store, false);
        player.addListener(listener);
        view.setPlayer(player);
        view.setKeepScreenOn(true);
        view.setResizeMode(RESIZE[store.getInt(Store.ASPECT, 0)]);
        if (view.getSubtitleView() != null) {   // ayarlardan altyazı boyutu
            float[] sizes = {0.045f, 0.0533f, 0.07f};
            view.getSubtitleView().setFractionalTextSize(sizes[Math.max(0, Math.min(2, store.getInt(Store.SUB_SIZE, 1)))]);
        }
        play(index);
    }

    private boolean isLive() {
        return current != null && current.kind == Item.LIVE;
    }

    private void play(int i) {
        saveProgress();
        index = (i + list.size()) % list.size();
        current = list.get(index);
        retries = 0;
        everPlayed = false;
        triedOther = false;
        readySince = 0;
        hideMessage();
        view.setUseController(!isLive());
        view.setControllerShowTimeoutMs(4000);
        start(isLive() ? PlayerFactory.liveUrl(store, current.url) : current.url);
        showBanner();
        if (isLive()) {
            store.addRecent(current.url);
            store.setLastChannel(current.url);
        } else {
            long pos = store.position(current.url);
            if (pos > 30000) {
                player.seekTo(pos);
                Toast.makeText(this, "Kaldığınız yerden devam ediliyor", Toast.LENGTH_SHORT).show();
            }
        }
    }

    private void start(String url) {
        player.setMediaItem(PlayerFactory.mediaItem(url, isLive()));
        player.prepare();
        player.setPlayWhenReady(true);
    }

    /** TS ile HLS arasında geçiş (biri açılmazsa diğeri denenir). */
    private String otherFormat(String url) {
        if (url.endsWith(".ts")) return url.substring(0, url.length() - 3) + ".m3u8";
        if (url.endsWith(".m3u8")) return url.substring(0, url.length() - 5) + ".ts";
        return url;
    }

    private String liveUrlNow() {
        String u = PlayerFactory.liveUrl(store, current.url);
        return triedOther ? otherFormat(u) : u;
    }

    private final Player.Listener listener = new Player.Listener() {
        @Override
        public void onPlaybackStateChanged(int state) {
            if (state == Player.STATE_READY) {
                everPlayed = true;
                readySince = System.currentTimeMillis();
                hideMessage();
            } else if (state == Player.STATE_ENDED) {
                if (isLive()) {
                    reconnect();   // canlı yayın "bitmez"; sunucu kesti
                } else {
                    store.savePosition(current.url, 0, 0);
                    if (current.kind == Item.EPISODE && index + 1 < list.size()) {
                        Toast.makeText(PlayerActivity.this, "Sıradaki bölüm", Toast.LENGTH_SHORT).show();
                        play(index + 1);
                    } else {
                        finish();
                    }
                }
            }
        }

        @Override
        public void onVideoSizeChanged(androidx.media3.common.VideoSize size) {
            updateResolution();
        }

        @Override
        public void onPlayerError(PlaybackException e) {
            if (isLive()) {
                // açılmadıysa aynı kanalı diğer biçimle (TS <-> HLS) dene
                if (!everPlayed && !triedOther && current.url.matches(".*\\.(ts|m3u8)$")) {
                    triedOther = true;
                    start(liveUrlNow());
                    return;
                }
                if (everPlayed || retries < 2) {
                    reconnect();
                    return;
                }
            }
            showMessage("Oynatılamadı: " + describe(e) + "\n\nGeri tuşuyla listeye dönebilirsiniz.");
        }
    };

    private String describe(PlaybackException e) {
        switch (e.errorCode) {
            case PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS:
                return "sunucu yayını vermedi (hesap bağlantı sınırı dolmuş ya da kanal kapalı olabilir)";
            case PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED:
            case PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT:
                return "bağlantı kurulamadı";
            case PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED:
            case PlaybackException.ERROR_CODE_DECODER_INIT_FAILED:
            case PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED:
                return "bu cihaz bu görüntü/ses biçimini desteklemiyor";
            default:
                return e.getErrorCodeName();
        }
    }

    private void reconnect() {
        if (readySince > 0 && System.currentTimeMillis() - readySince > 30000) retries = 0;   // uzun süre sorunsuzdu
        if (retries >= MAX_RETRY) {
            showMessage("Yayın tekrar tekrar koptu. Kanal kapalı olabilir.\nYukarı/aşağı ile başka kanal seçin.");
            return;
        }
        retries++;
        showMessage("Bağlantı koptu, yeniden bağlanılıyor (" + retries + "/" + MAX_RETRY + ")...");
        final Item item = current;
        ui.postDelayed(() -> {
            if (current != item || isFinishing()) return;
            readySince = 0;
            start(liveUrlNow());
        }, Math.min(1000L * retries, 5000L));
    }

    // ------------------------------------------------------------------ ekran bilgileri

    private void showBanner() {
        boolean live = isLive();
        bannerNum.setText(live ? String.valueOf(current.num > 0 ? current.num : index + 1) : "");
        bannerNum.setVisibility(live ? View.VISIBLE : View.GONE);
        bannerName.setText(current.name);
        bannerSub.setText(live ? "" : current.group);
        Images.load(bannerLogo, current.logo, 160);
        updateResolution();
        bannerEpg.setVisibility(View.INVISIBLE);
        bannerProgress.setVisibility(live ? View.INVISIBLE : View.GONE);
        banner.setVisibility(View.VISIBLE);
        ui.removeCallbacks(hideBanner);
        ui.postDelayed(hideBanner, 6000);
        if (live && repo != null) {
            final Item ch = current;
            repo.shortEpg(ch, new Repo.Cb<List<Repo.Prog>>() {
                @Override
                public void ok(List<Repo.Prog> l) {
                    if (ch != current || l.isEmpty()) return;
                    Repo.Prog now = l.get(0);
                    bannerNow.setText(android.text.format.DateFormat.format("HH:mm", now.start) + "   " + now.title);
                    bannerNext.setText(l.size() > 1 ? android.text.format.DateFormat.format("HH:mm", l.get(1).start) + "   " + l.get(1).title : "");
                    bannerEpg.setVisibility(View.VISIBLE);
                    bannerProgress.setProgress(now.progress());
                    bannerProgress.setVisibility(View.VISIBLE);
                }

                @Override
                public void fail(String m) {
                }
            });
        }
    }

    /** Görüntü çözünürlüğü (örn. 1920x1080) logonun altında. */
    private void updateResolution() {
        androidx.media3.common.VideoSize v = player != null ? player.getVideoSize() : null;
        bannerRes.setText(v != null && v.width > 0 ? v.width + "x" + v.height : "");
    }

    private final Runnable hideBanner = () -> banner.setVisibility(View.GONE);

    private void showMessage(String s) {
        message.setText(s);
        message.setVisibility(View.VISIBLE);
    }

    private void hideMessage() {
        message.setVisibility(View.GONE);
    }

    // ------------------------------------------------------------------ menü

    private void showMenu() {
        List<String> opts = new ArrayList<>();
        final List<Runnable> acts = new ArrayList<>();
        opts.add("🔊  Ses dili");
        acts.add(() -> trackDialog(C.TRACK_TYPE_AUDIO, "Ses dili"));
        opts.add("💬  Altyazı");
        acts.add(() -> trackDialog(C.TRACK_TYPE_TEXT, "Altyazı"));
        final int aspect = store.getInt(Store.ASPECT, 0);
        opts.add("⛶  Görüntü oranı: " + ASPECT[aspect]);
        acts.add(() -> {
            int next = (aspect + 1) % 3;
            store.setInt(Store.ASPECT, next);
            view.setResizeMode(RESIZE[next]);
            Toast.makeText(this, "Görüntü oranı: " + ASPECT[next], Toast.LENGTH_SHORT).show();
        });
        if (isLive()) {
            opts.add("📋  Yayın akışı");
            acts.add(this::dayEpg);
            if (current.archive > 0) {
                opts.add("⏪  Geriye dönük izle");
                acts.add(() -> Dialogs.guide(this, repo, current, true));
            }
            opts.add(store.isFav(current) ? "★  Favorilerden çıkar" : "☆  Favorilere ekle");
            acts.add(() -> Toast.makeText(this, store.toggleFav(current) ? "★ Favorilere eklendi" : "Favorilerden çıkarıldı",
                    Toast.LENGTH_SHORT).show());
            opts.add("⟳  Kanalı yeniden başlat");
            acts.add(() -> play(index));
        }
        opts.add("↗  Harici oynatıcıda aç");
        acts.add(() -> {
            android.content.Intent i = new android.content.Intent(android.content.Intent.ACTION_VIEW)
                    .setDataAndType(android.net.Uri.parse(isLive() ? liveUrlNow() : current.url), "video/*");
            try {
                player.pause();
                startActivity(android.content.Intent.createChooser(i, "Oynatıcı seçin"));
            } catch (Exception ex) {
                Toast.makeText(this, "Harici oynatıcı bulunamadı", Toast.LENGTH_SHORT).show();
            }
        });
        new AlertDialog.Builder(this, MainActivity.DIALOG_THEME)
                .setTitle(current.name)
                .setItems(opts.toArray(new String[0]), (d, w) -> acts.get(w).run())
                .show();
    }

    private void trackDialog(int type, String title) {
        boolean has = false;
        for (androidx.media3.common.Tracks.Group g : player.getCurrentTracks().getGroups()) if (g.getType() == type) has = true;
        if (!has) {
            Toast.makeText(this, type == C.TRACK_TYPE_TEXT ? "Bu yayında altyazı yok" : "Bu yayında tek ses dili var", Toast.LENGTH_SHORT).show();
            return;
        }
        new TrackSelectionDialogBuilder(this, title, player, type)
                .setTheme(MainActivity.DIALOG_THEME)
                .setAllowAdaptiveSelections(false)
                .setShowDisableOption(type == C.TRACK_TYPE_TEXT)
                .build().show();
    }

    private void dayEpg() {
        if (repo != null) Dialogs.guide(this, repo, current, false);
    }

    // ------------------------------------------------------------------ kumanda

    @Override
    public boolean dispatchKeyEvent(KeyEvent e) {
        int k = e.getKeyCode();
        boolean down = e.getAction() == KeyEvent.ACTION_DOWN;

        // kanal listesi açıkken tuşlar listede gezinir
        if (zap.getVisibility() == View.VISIBLE) {
            okDown = false;   // listede verilen OK, liste kapanınca tekrar işlenmesin
            ui.removeCallbacks(hideZapRun);
            ui.postDelayed(hideZapRun, 10000);
            if (down && k == KeyEvent.KEYCODE_BACK) {
                hideZap();
                return true;
            }
            if (k == KeyEvent.KEYCODE_BACK) return true;
            return super.dispatchKeyEvent(e);
        }

        if (down && (k == KeyEvent.KEYCODE_MENU || k == KeyEvent.KEYCODE_SETTINGS || k == KeyEvent.KEYCODE_PROG_RED)) {
            showMenu();
            return true;
        }
        // Menü tuşu olmayan kumandalar (ör. Google TV kumandası): OK'e uzun basınca menü.
        // Menü tuş bırakılınca açılır; basılıyken açılan pencere odağı alamayabiliyor.
        if (Remote.isOk(k)) {
            if (down) {
                if (e.getRepeatCount() == 0) {
                    okDown = true;
                    okLong = false;
                } else {
                    okLong = true;
                }
                if (isLive()) return true;
                if (okLong) return true;
            } else {
                boolean mine = okDown;   // başka bir ekranda başlamış basışın bırakılması sayılmaz
                okDown = false;
                if (okLong) {
                    okLong = false;
                    if (mine) showMenu();
                    return true;
                }
                if (isLive()) {
                    if (mine) {
                        showZap();   // OK: kanal listesi
                    }
                    return true;
                }
            }
        }
        if (isLive() && down) {
            if (k == KeyEvent.KEYCODE_DPAD_UP || k == KeyEvent.KEYCODE_CHANNEL_UP) {
                play(index - 1 + (k == KeyEvent.KEYCODE_CHANNEL_UP ? 2 : 0));
                return true;
            }
            if (k == KeyEvent.KEYCODE_DPAD_DOWN || k == KeyEvent.KEYCODE_CHANNEL_DOWN) {
                play(index + 1 - (k == KeyEvent.KEYCODE_CHANNEL_DOWN ? 2 : 0));
                return true;
            }
            if (k == KeyEvent.KEYCODE_DPAD_LEFT) {   // ◀ önceki kanal
                play(index - 1);
                return true;
            }
            if (k == KeyEvent.KEYCODE_DPAD_RIGHT) {   // sonraki kanal ▶
                play(index + 1);
                return true;
            }
            if (k == KeyEvent.KEYCODE_INFO) {
                showBanner();
                return true;
            }
            if (k == KeyEvent.KEYCODE_GUIDE) {
                dayEpg();
                return true;
            }
            if (k == KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE || k == KeyEvent.KEYCODE_MEDIA_PLAY || k == KeyEvent.KEYCODE_MEDIA_PAUSE) {
                boolean play = k == KeyEvent.KEYCODE_MEDIA_PLAY || (k == KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE && !player.getPlayWhenReady());
                player.setPlayWhenReady(play);
                if (play && player.getPlaybackState() == Player.STATE_IDLE) start(liveUrlNow());
                if (play) hideMessage();
                else showMessage("⏸  Duraklatıldı");
                return true;
            }
            if (k >= KeyEvent.KEYCODE_0 && k <= KeyEvent.KEYCODE_9) {
                digits.append((char) ('0' + k - KeyEvent.KEYCODE_0));
                bannerNum.setText(digits);
                bannerName.setText("Kanal numarası...");
                bannerSub.setText("");
                bannerEpg.setVisibility(View.INVISIBLE);
                bannerProgress.setVisibility(View.INVISIBLE);
                banner.setVisibility(View.VISIBLE);
                ui.removeCallbacks(jumpToDigits);
                ui.postDelayed(jumpToDigits, 1500);
                return true;
            }
        }
        if (isLive()) return super.dispatchKeyEvent(e);
        // film/bölüm: tuşlar oynatıcı kontrollerine (ileri/geri sarma, duraklat)
        return view.dispatchKeyEvent(e) || super.dispatchKeyEvent(e);
    }

    // ------------------------------------------------------------------ kanal listesi (zap)

    private void showZap() {
        if (!isLive()) return;
        banner.setVisibility(View.GONE);
        zapTitle.setText(Session.title.isEmpty() ? "Kanallar" : Session.title);
        zapAdapter.set(list, false, 0);
        zapAdapter.setPlaying(current.url);
        zap.setVisibility(View.VISIBLE);
        ((androidx.recyclerview.widget.LinearLayoutManager) zapList.getLayoutManager()).scrollToPositionWithOffset(index, 200);
        zapList.post(() -> {
            View v = zapList.getLayoutManager().findViewByPosition(index);
            if (v != null) v.requestFocus();
            else zapList.requestFocus();
        });
        ui.removeCallbacks(hideZapRun);
        ui.postDelayed(hideZapRun, 10000);
    }

    private void hideZap() {
        zap.setVisibility(View.GONE);
        ui.removeCallbacks(hideZapRun);
    }

    private final Runnable hideZapRun = this::hideZap;

    private final Runnable jumpToDigits = () -> {
        int n;
        try {
            n = Integer.parseInt(digits.toString());
        } catch (NumberFormatException ex) {
            n = 0;
        }
        digits.setLength(0);
        if (n >= 1 && n <= list.size()) play(n - 1);
        else showBanner();
    };

    // ------------------------------------------------------------------ yaşam döngüsü

    private void saveProgress() {
        if (player == null || current == null || isLive()) return;
        long pos = player.getCurrentPosition(), dur = player.getDuration();
        if (dur != C.TIME_UNSET && dur > 0 && pos > dur - 60000) store.savePosition(current.url, 0, 0);
        else if (pos > 30000) store.savePosition(current.url, pos, dur == C.TIME_UNSET ? 0 : dur);
    }

    private final Runnable periodicSave = new Runnable() {
        @Override
        public void run() {
            saveProgress();
            ui.postDelayed(this, 15000);
        }
    };

    @Override
    protected void onStart() {
        super.onStart();
        ui.postDelayed(periodicSave, 15000);
        if (player != null && player.getPlaybackState() == Player.STATE_IDLE && current != null) {
            start(isLive() ? liveUrlNow() : current.url);   // arka plandan dönünce
            long pos = isLive() ? 0 : store.position(current.url);
            if (pos > 0) player.seekTo(pos);
        }
    }

    @Override
    protected void onStop() {
        super.onStop();
        saveProgress();
        ui.removeCallbacksAndMessages(null);
        if (player != null) player.stop();   // TV'de arka planda yayın açık kalmasın (bağlantı sınırı)
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        if (player != null) {
            player.release();
            player = null;
        }
    }
}
