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

import android.graphics.Color;
import android.os.Build;
import android.view.Display;
import android.widget.LinearLayout;

import androidx.media3.common.Format;
import androidx.media3.common.TrackSelectionOverride;
import androidx.media3.common.TrackSelectionParameters;
import androidx.media3.common.Tracks;
import androidx.media3.exoplayer.DecoderCounters;
import androidx.media3.exoplayer.analytics.AnalyticsListener;
import androidx.media3.ui.CaptionStyleCompat;
import androidx.media3.ui.SubtitleView;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Tam ekran oynatıcı.
 * Canlı: yukarı/aşağı (veya CH+/CH-) kanal değiştirir, rakam tuşlarıyla kanal numarası girilir, OK bilgi gösterir.
 * Film/bölüm: oynatıcı kontrolleri, kaldığı yerden devam, bölüm bitince sıradaki.
 * Seçenekler çubuğu (canlıda ▲, her yerde Menü / uzun OK): altyazı aç-kapat, ses dili, görüntü oranı, yayın akışı...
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

    private View opts;
    private LinearLayout optsRow;
    private TextView optsTitle, stats;
    private final List<Label> optLabels = new ArrayList<>();
    private int stalls;
    private float matchedFps;

    private interface Label {
        String get();
    }

    private static final String[] SUB = {"Küçük", "Normal", "Büyük"};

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
        opts = findViewById(R.id.opts);
        optsRow = findViewById(R.id.optsRow);
        optsTitle = findViewById(R.id.optsTitle);
        stats = findViewById(R.id.stats);
        applySubStyle();
        player.addAnalyticsListener(new AnalyticsListener() {
            @Override
            public void onVideoInputFormatChanged(EventTime t, Format f, androidx.media3.exoplayer.DecoderReuseEvaluation r) {
                if (f.frameRate > 0) matchFrameRate(f.frameRate);
            }
        });
        // film/bölümde oynatıcı kontrolleri görünürken seçenekler de üstte görünsün (▲ ile ulaşılır)
        view.setControllerVisibilityListener((PlayerView.ControllerVisibilityListener) vis -> {
            if (isLive()) return;
            if (vis == View.VISIBLE) showOptions(false);
            else if (!opts.hasFocus()) hideOptions();
        });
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
        stalls = 0;
        ui.removeCallbacks(measureFps);
        // önceki içerikte elle seçilen parçalar sıfırlansın; altyazı kapalıysa kapalı kalsın
        player.setTrackSelectionParameters(player.getTrackSelectionParameters().buildUpon()
                .clearOverrides()
                .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, store.getBool(Store.SUBS_OFF))
                .build());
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
                if (!everPlayed) {   // kare hızı bilinmiyorsa (TS yayınlarda çoğu zaman) ölç
                    ui.removeCallbacks(measureFps);
                    ui.postDelayed(measureFps, 3000);
                }
                everPlayed = true;
                readySince = System.currentTimeMillis();
                hideMessage();
            } else if (state == Player.STATE_BUFFERING && everPlayed) {
                stalls++;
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
        public void onTracksChanged(Tracks tracks) {
            if (opts.getVisibility() == View.VISIBLE) refreshOpts();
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

    // ------------------------------------------------------------------ seçenekler çubuğu

    private int dp(int v) {
        return (int) (v * getResources().getDisplayMetrics().density + 0.5f);
    }

    private void addOpt(Label label, Runnable act) {
        TextView b = new TextView(this, null, 0, R.style.PillButton);
        b.setTextSize(16);
        b.setSingleLine(true);
        b.setText(label.get());
        b.setOnClickListener(v -> {
            act.run();
            refreshOpts();
            bumpOpts();
        });
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.setMarginStart(dp(10));
        optsRow.addView(b, lp);
        optLabels.add(label);
    }

    private void refreshOpts() {
        for (int i = 0; i < optsRow.getChildCount() && i < optLabels.size(); i++)
            ((TextView) optsRow.getChildAt(i)).setText(optLabels.get(i).get());
    }

    private void showOptions(boolean focus) {
        if (current == null) return;
        boolean wasVisible = opts.getVisibility() == View.VISIBLE;
        if (!wasVisible) {
            optsRow.removeAllViews();
            optLabels.clear();
            addOpt(() -> "💬  Altyazı: " + trackLabel(C.TRACK_TYPE_TEXT), () -> cycleTrack(C.TRACK_TYPE_TEXT));
            addOpt(() -> "Aa  Altyazı boyutu: " + SUB[subSize()], () -> {
                store.setInt(Store.SUB_SIZE, (subSize() + 1) % 3);
                applySubStyle();
            });
            addOpt(() -> "🔊  Ses: " + trackLabel(C.TRACK_TYPE_AUDIO), () -> cycleTrack(C.TRACK_TYPE_AUDIO));
            addOpt(() -> "⛶  Görüntü: " + ASPECT[store.getInt(Store.ASPECT, 0)], () -> {
                int next = (store.getInt(Store.ASPECT, 0) + 1) % 3;
                store.setInt(Store.ASPECT, next);
                view.setResizeMode(RESIZE[next]);
            });
            if (isLive()) {
                addOpt(() -> "📋  Yayın akışı", () -> {
                    hideOptions();
                    dayEpg();
                });
                if (current.archive > 0) addOpt(() -> "⏪  Geriye dönük izle", () -> {
                    hideOptions();
                    Dialogs.guide(this, repo, current, true);
                });
                addOpt(() -> store.isFav(current) ? "★  Favoride" : "☆  Favorilere ekle", () -> store.toggleFav(current));
                addOpt(() -> "⟳  Yeniden bağlan", () -> play(index));
            } else {
                addOpt(() -> "⟲  Baştan başlat", () -> player.seekTo(0));
            }
            addOpt(() -> "ℹ  Yayın bilgisi: " + (store.getBool(Store.STATS) ? "Açık" : "Kapalı"), () -> {
                store.setBool(Store.STATS, !store.getBool(Store.STATS));
                ui.removeCallbacks(statsRun);
                statsRun.run();
            });
            addOpt(() -> "🎞  Kare hızı eşleme: " + (store.getBool(Store.AFR_OFF) ? "Kapalı" : "Açık"), () -> {
                boolean off = !store.getBool(Store.AFR_OFF);
                store.setBool(Store.AFR_OFF, off);
                if (off) setDisplayMode(0);
                else if (matchedFps > 0) {
                    float f = matchedFps;
                    matchedFps = 0;
                    matchFrameRate(f);
                }
            });
            addOpt(() -> "↗  Harici oynatıcı", () -> {
                hideOptions();
                openExternal();
            });
        } else {
            refreshOpts();
        }
        optsTitle.setText(current.name + (isLive() ? "    ◀ ▶ gezin · OK seç · ▼ kapat" : "    ◀ ▶ gezin · OK seç · ▼ oynatıcı"));
        banner.setVisibility(View.GONE);
        opts.setVisibility(View.VISIBLE);
        if (focus && !opts.hasFocus() && optsRow.getChildCount() > 0) optsRow.getChildAt(0).requestFocus();
        bumpOpts();
    }

    private void bumpOpts() {
        ui.removeCallbacks(hideOptsRun);
        ui.postDelayed(hideOptsRun, 10000);
    }

    private void hideOptions() {
        ui.removeCallbacks(hideOptsRun);
        if (opts.hasFocus()) {
            View f = getCurrentFocus();
            if (f != null) f.clearFocus();
        }
        opts.setVisibility(View.GONE);
    }

    private final Runnable hideOptsRun = () -> {
        if (!isLive() && view.isControllerFullyVisible() && !opts.hasFocus()) return;
        hideOptions();
    };

    private void openExternal() {
        android.content.Intent i = new android.content.Intent(android.content.Intent.ACTION_VIEW)
                .setDataAndType(android.net.Uri.parse(isLive() ? liveUrlNow() : current.url), "video/*");
        try {
            player.pause();
            startActivity(android.content.Intent.createChooser(i, "Oynatıcı seçin"));
        } catch (Exception ex) {
            Toast.makeText(this, "Harici oynatıcı bulunamadı", Toast.LENGTH_SHORT).show();
        }
    }

    // ---- altyazı / ses parçaları

    private static final class Tr {
        final Tracks.Group g;
        final int i;

        Tr(Tracks.Group g, int i) {
            this.g = g;
            this.i = i;
        }
    }

    private List<Tr> tracks(int type) {
        List<Tr> l = new ArrayList<>();
        for (Tracks.Group g : player.getCurrentTracks().getGroups())
            if (g.getType() == type) for (int i = 0; i < g.length; i++) if (g.isTrackSupported(i)) l.add(new Tr(g, i));
        return l;
    }

    private static int selected(List<Tr> l) {
        for (int k = 0; k < l.size(); k++) if (l.get(k).g.isTrackSelected(l.get(k).i)) return k;
        return -1;
    }

    private static String trackName(Tr t, int k) {
        Format f = t.g.getTrackFormat(t.i);
        String lang = f.language == null || "und".equals(f.language) ? ""
                : new Locale(f.language).getDisplayLanguage(new Locale("tr"));
        String label = f.label == null ? "" : f.label.trim();
        String s = lang.isEmpty() ? label : label.isEmpty() || label.equalsIgnoreCase(lang) ? lang : lang + " · " + label;
        if ((f.selectionFlags & C.SELECTION_FLAG_FORCED) != 0 && !s.toLowerCase(Locale.ROOT).contains("forced")) s += " · zorunlu";
        if (s.isEmpty()) s = (k + 1) + ". parça";
        return s.substring(0, 1).toUpperCase(new Locale("tr")) + s.substring(1);
    }

    private boolean textOff() {
        return player.getTrackSelectionParameters().disabledTrackTypes.contains(C.TRACK_TYPE_TEXT);
    }

    private String trackLabel(int type) {
        List<Tr> l = tracks(type);
        if (l.isEmpty()) return type == C.TRACK_TYPE_TEXT ? (textOff() ? "Kapalı" : "yok") : "—";
        if (type == C.TRACK_TYPE_TEXT && textOff()) return "Kapalı";
        int s = selected(l);
        if (s < 0) return type == C.TRACK_TYPE_TEXT ? "Kapalı" : "—";
        String n = trackName(l.get(s), s);
        return l.size() > 1 ? n + " (" + (s + 1) + "/" + l.size() + ")" : n;
    }

    /** Parça az ise sırayla değiştir; çoksa listeden seçtir. */
    private void cycleTrack(int type) {
        List<Tr> l = tracks(type);
        boolean text = type == C.TRACK_TYPE_TEXT;
        if (l.size() <= 2) {
            stepTrack(type);
            return;
        }
        List<String> names = new ArrayList<>();
        if (text) names.add("Kapalı");
        for (int k = 0; k < l.size(); k++) names.add(trackName(l.get(k), k));
        int cur = text && textOff() ? -1 : selected(l);
        int checked = text ? cur + 1 : Math.max(0, cur);
        new AlertDialog.Builder(this, MainActivity.DIALOG_THEME)
                .setTitle(text ? "Altyazı" : "Ses dili")
                .setSingleChoiceItems(names.toArray(new String[0]), checked, (d, w) -> {
                    selectTrack(type, l, text ? w - 1 : w);
                    d.dismiss();
                })
                .show();
    }

    /** Altyazı: Kapalı → 1. → 2. → Kapalı. Ses: parçalar arasında döner. */
    private void stepTrack(int type) {
        List<Tr> l = tracks(type);
        boolean text = type == C.TRACK_TYPE_TEXT;
        if (l.isEmpty()) {
            Toast.makeText(this, text ? "Bu yayında altyazı yok" : "Ses parçası bulunamadı", Toast.LENGTH_SHORT).show();
            return;
        }
        int cur = text && textOff() ? -1 : selected(l);
        int next;
        if (text) {
            next = cur + 1 >= l.size() ? -1 : cur + 1;
        } else {
            if (l.size() == 1) {
                Toast.makeText(this, "Bu yayında tek ses dili var", Toast.LENGTH_SHORT).show();
                return;
            }
            next = (cur + 1) % l.size();
        }
        selectTrack(type, l, next);
    }

    /** next = -1: altyazıyı kapat. */
    private void selectTrack(int type, List<Tr> l, int next) {
        boolean text = type == C.TRACK_TYPE_TEXT;
        TrackSelectionParameters.Builder b = player.getTrackSelectionParameters().buildUpon().clearOverridesOfType(type);
        if (next < 0) {
            b.setTrackTypeDisabled(type, true);
        } else {
            Tr t = l.get(next);
            b.setTrackTypeDisabled(type, false).setOverrideForType(new TrackSelectionOverride(t.g.getMediaTrackGroup(), t.i));
            String lang = t.g.getTrackFormat(t.i).language;   // sonraki bölümlerde de aynı dil seçilsin
            if (lang != null && !"und".equals(lang)) {
                if (text) b.setPreferredTextLanguage(lang);
                else b.setPreferredAudioLanguage(lang);
            }
        }
        player.setTrackSelectionParameters(b.build());
        if (text) store.setBool(Store.SUBS_OFF, next < 0);
    }

    private int subSize() {
        return Math.max(0, Math.min(2, store.getInt(Store.SUB_SIZE, 1)));
    }

    /** Okunaklı altyazı: beyaz yazı, siyah kenar; boyut ayardan. */
    private void applySubStyle() {
        SubtitleView sv = view.getSubtitleView();
        if (sv == null) return;
        float[] sizes = {0.045f, 0.0533f, 0.07f};
        sv.setApplyEmbeddedFontSizes(false);
        sv.setFractionalTextSize(sizes[subSize()]);
        sv.setStyle(new CaptionStyleCompat(Color.WHITE, Color.TRANSPARENT, Color.TRANSPARENT,
                CaptionStyleCompat.EDGE_TYPE_OUTLINE, Color.BLACK, null));
        sv.setBottomPaddingFraction(0.06f);
    }

    // ---- kare hızı eşleme: 25/50 fps yayını 60 Hz ekranda oynatmak düzenli tekleme (titreme) yapar

    private static final float[] RATES = {23.976f, 24f, 25f, 29.97f, 30f, 50f, 59.94f, 60f};

    /** Kare hızı yayından okunamazsa çizilen kare sayısından ölç. */
    private long fpsFrames, fpsTime;
    private final Runnable measureFps = new Runnable() {
        @Override
        public void run() {
            if (player == null || store.getBool(Store.AFR_OFF)) return;
            Format v = player.getVideoFormat();
            if (v != null && v.frameRate > 0) {
                matchFrameRate(v.frameRate);
                return;
            }
            DecoderCounters dc = player.getVideoDecoderCounters();
            if (dc == null) return;
            dc.ensureUpdated();
            long frames = dc.renderedOutputBufferCount + dc.droppedBufferCount + dc.skippedOutputBufferCount;
            long now = System.currentTimeMillis();
            if (fpsTime == 0 || player.getPlaybackState() != Player.STATE_READY) {
                fpsFrames = frames;
                fpsTime = now;
                ui.postDelayed(this, 3000);
                return;
            }
            float fps = (frames - fpsFrames) * 1000f / (now - fpsTime);
            fpsTime = 0;
            float best = 0;
            for (float r : RATES) if (Math.abs(r - fps) / r < 0.08f && (best == 0 || Math.abs(r - fps) < Math.abs(best - fps))) best = r;
            if (best > 0) matchFrameRate(best);
        }
    };

    private void matchFrameRate(float fps) {
        if (Build.VERSION.SDK_INT < 23 || store.getBool(Store.AFR_OFF) || fps <= 0) return;
        if (Math.abs(fps - matchedFps) < 0.01f) return;
        matchedFps = fps;
        Display d = getWindowManager().getDefaultDisplay();
        Display.Mode cur = d.getMode();
        Display.Mode best = null;
        double bestScore = Double.MAX_VALUE;
        for (Display.Mode m : d.getSupportedModes()) {
            if (m.getPhysicalWidth() != cur.getPhysicalWidth() || m.getPhysicalHeight() != cur.getPhysicalHeight()) continue;
            double mult = m.getRefreshRate() / fps;
            long n = Math.round(mult);
            if (n < 1 || Math.abs(mult - n) > 0.012) continue;
            double score = (m.getRefreshRate() < 47 ? 100 : 0) + n;   // 25 Hz gibi düşük modlar yerine 50 Hz
            if (score < bestScore) {
                bestScore = score;
                best = m;
            }
        }
        if (best != null && best.getModeId() != cur.getModeId()) setDisplayMode(best.getModeId());
    }

    private void setDisplayMode(int id) {
        if (Build.VERSION.SDK_INT < 23) return;
        WindowManager.LayoutParams lp = getWindow().getAttributes();
        if (lp.preferredDisplayModeId == id) return;
        lp.preferredDisplayModeId = id;
        getWindow().setAttributes(lp);
    }

    // ---- yayın bilgisi

    private final Runnable statsRun = new Runnable() {
        @Override
        public void run() {
            updateStats();
            if (store.getBool(Store.STATS)) ui.postDelayed(this, 1000);
        }
    };

    private static String codec(String mime) {
        if (mime == null) return "?";
        int i = mime.indexOf('/');
        return (i >= 0 ? mime.substring(i + 1) : mime).toUpperCase(Locale.ROOT);
    }

    private void updateStats() {
        if (player == null || !store.getBool(Store.STATS)) {
            stats.setVisibility(View.GONE);
            return;
        }
        StringBuilder s = new StringBuilder();
        Format v = player.getVideoFormat(), a = player.getAudioFormat();
        if (v != null) {
            s.append("Görüntü  ").append(v.width).append('x').append(v.height).append("  ").append(codec(v.sampleMimeType));
            if (v.frameRate > 0) s.append(String.format(Locale.ROOT, "  %.2f fps", v.frameRate));
            else if (matchedFps > 0) s.append(String.format(Locale.ROOT, "  ~%.2f fps", matchedFps));
            s.append('\n');
        }
        if (a != null) s.append("Ses      ").append(codec(a.sampleMimeType)).append("  ").append(a.channelCount).append(" kanal\n");
        if (Build.VERSION.SDK_INT >= 23)
            s.append(String.format(Locale.ROOT, "Ekran    %.2f Hz\n", getWindowManager().getDefaultDisplay().getRefreshRate()));
        s.append(String.format(Locale.ROOT, "Tampon   %.1f sn\n", player.getTotalBufferedDuration() / 1000f));
        s.append("Takılma  ").append(stalls);
        DecoderCounters dc = player.getVideoDecoderCounters();
        if (dc != null) {
            dc.ensureUpdated();
            s.append("\nDüşen kare  ").append(dc.droppedBufferCount).append(" / ").append(dc.renderedOutputBufferCount);
        }
        stats.setText(s);
        stats.setVisibility(View.VISIBLE);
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

        // seçenekler çubuğunda gezinme
        if (opts.getVisibility() == View.VISIBLE && (isLive() || opts.hasFocus())) {
            okDown = false;
            bumpOpts();
            if (k == KeyEvent.KEYCODE_BACK) {
                if (down) hideOptions();
                return true;
            }
            if (down && k == KeyEvent.KEYCODE_DPAD_DOWN) {
                hideOptions();
                if (!isLive()) view.showController();
                return true;
            }
            if (down && k == KeyEvent.KEYCODE_DPAD_UP) return true;
            return super.dispatchKeyEvent(e);
        }

        if (down && (k == KeyEvent.KEYCODE_MENU || k == KeyEvent.KEYCODE_SETTINGS || k == KeyEvent.KEYCODE_PROG_RED)) {
            showOptions(true);
            return true;
        }
        if (down && k == KeyEvent.KEYCODE_CAPTIONS) {   // kumandada altyazı tuşu varsa
            cycleTrack(C.TRACK_TYPE_TEXT);
            showOptions(false);
            return true;
        }
        // Menü tuşu olmayan kumandalar (ör. Google TV kumandası): OK'e uzun basınca seçenekler.
        // Tuş bırakılınca açılır; basılıyken açılan çubuk odağı alamayabiliyor.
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
                    if (mine) showOptions(true);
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
            if (k == KeyEvent.KEYCODE_DPAD_UP) {   // ▲ seçenekler (altyazı, ses...)
                showOptions(true);
                return true;
            }
            if (k == KeyEvent.KEYCODE_DPAD_DOWN) {   // ▼ kanal listesi
                showZap();
                return true;
            }
            if (k == KeyEvent.KEYCODE_CHANNEL_UP) {
                play(index + 1);
                return true;
            }
            if (k == KeyEvent.KEYCODE_CHANNEL_DOWN) {
                play(index - 1);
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
        hideOptions();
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
        ui.post(statsRun);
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
