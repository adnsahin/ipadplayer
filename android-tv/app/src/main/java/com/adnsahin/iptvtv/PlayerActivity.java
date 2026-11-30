package com.adnsahin.iptvtv;

import android.app.Activity;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.KeyEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.ImageView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.media3.common.C;
import androidx.media3.common.MediaItem;
import androidx.media3.common.MimeTypes;
import androidx.media3.common.PlaybackException;
import androidx.media3.common.Player;
import androidx.media3.datasource.DefaultHttpDataSource;
import androidx.media3.exoplayer.DefaultLoadControl;
import androidx.media3.exoplayer.DefaultRenderersFactory;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory;
import androidx.media3.extractor.DefaultExtractorsFactory;
import androidx.media3.extractor.ts.DefaultTsPayloadReaderFactory;
import androidx.media3.ui.PlayerView;

import java.util.List;

/**
 * Tam ekran oynatıcı.
 * Canlı: yukarı/aşağı (veya CH+/CH-) kanal değiştirir, rakam tuşlarıyla kanal numarası girilir, OK bilgi gösterir.
 * Film/bölüm: oynatıcı kontrolleri, kaldığı yerden devam, bölüm bitince sıradaki.
 */
public class PlayerActivity extends Activity {
    private static final int MAX_RETRY = 10;

    private ExoPlayer player;
    private PlayerView view;
    private Store store;
    private List<Item> list;
    private int index;
    private Item current;

    private View banner;
    private TextView bannerNum, bannerName, bannerSub, message;
    private ImageView bannerLogo;

    private final Handler ui = new Handler(Looper.getMainLooper());
    private int retries;
    private boolean everPlayed, triedHls;
    private long readySince;
    private final StringBuilder digits = new StringBuilder();

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        setContentView(R.layout.activity_player);
        store = new Store(this);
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
        bannerLogo = findViewById(R.id.bannerLogo);
        message = findViewById(R.id.message);

        DefaultHttpDataSource.Factory http = new DefaultHttpDataSource.Factory()
                .setUserAgent(Repo.UA)
                .setAllowCrossProtocolRedirects(true)
                .setConnectTimeoutMs(15000)
                .setReadTimeoutMs(30000);
        // IPTV TS akışları için: anahtar kare beklemeden başla, erişim birimlerini kendin bul
        DefaultExtractorsFactory extractors = new DefaultExtractorsFactory()
                .setTsExtractorFlags(DefaultTsPayloadReaderFactory.FLAG_ALLOW_NON_IDR_KEYFRAMES
                        | DefaultTsPayloadReaderFactory.FLAG_DETECT_ACCESS_UNITS);
        // Takılmasın diye daha geniş tampon; yine de 2 sn dolunca oynatmaya başlar
        DefaultLoadControl load = new DefaultLoadControl.Builder()
                .setBufferDurationsMs(20000, 60000, 2000, 4000)
                .setPrioritizeTimeOverSizeThresholds(true)
                .build();
        DefaultRenderersFactory renderers = new DefaultRenderersFactory(this)
                .setEnableDecoderFallback(true)
                .setExtensionRendererMode(DefaultRenderersFactory.EXTENSION_RENDERER_MODE_ON);

        player = new ExoPlayer.Builder(this, renderers)
                .setMediaSourceFactory(new DefaultMediaSourceFactory(http, extractors))
                .setLoadControl(load)
                .build();
        player.addListener(listener);
        view.setPlayer(player);
        view.setKeepScreenOn(true);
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
        triedHls = false;
        readySince = 0;
        hideMessage();
        view.setUseController(!isLive());
        view.setControllerShowTimeoutMs(4000);
        start(current.url);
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
        MediaItem.Builder mi = new MediaItem.Builder().setUri(Uri.parse(url));
        if (url.contains(".m3u8")) mi.setMimeType(MimeTypes.APPLICATION_M3U8);
        if (isLive()) {
            // canlı yayında mümkün olan en canlı noktadan ama güvenli mesafeyle oynat
            mi.setLiveConfiguration(new MediaItem.LiveConfiguration.Builder().setTargetOffsetMs(8000).build());
        }
        player.setMediaItem(mi.build());
        player.prepare();
        player.setPlayWhenReady(true);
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
                    store.savePosition(current.url, 0);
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
        public void onPlayerError(PlaybackException e) {
            if (isLive()) {
                // TS açılmadıysa aynı kanalı HLS (m3u8) ile dene
                if (!everPlayed && !triedHls && current.url.endsWith(".ts")) {
                    triedHls = true;
                    start(current.url.substring(0, current.url.length() - 3) + ".m3u8");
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
            start(triedHls ? item.url.replace(".ts", ".m3u8") : item.url);
        }, Math.min(1000L * retries, 5000L));
    }

    // ------------------------------------------------------------------ ekran bilgileri

    private void showBanner() {
        bannerNum.setText(isLive() ? String.valueOf(index + 1) : "");
        bannerNum.setVisibility(isLive() ? View.VISIBLE : View.GONE);
        bannerName.setText(current.name);
        bannerSub.setText(current.group + (Session.title.isEmpty() || Session.title.equals(current.group) ? "" : "  ·  " + Session.title));
        Images.load(bannerLogo, current.logo, 180);
        banner.setVisibility(View.VISIBLE);
        ui.removeCallbacks(hideBanner);
        ui.postDelayed(hideBanner, 4000);
    }

    private final Runnable hideBanner = () -> banner.setVisibility(View.GONE);

    private void showMessage(String s) {
        message.setText(s);
        message.setVisibility(View.VISIBLE);
    }

    private void hideMessage() {
        message.setVisibility(View.GONE);
    }

    // ------------------------------------------------------------------ kumanda

    @Override
    public boolean dispatchKeyEvent(KeyEvent e) {
        if (isLive() && e.getAction() == KeyEvent.ACTION_DOWN) {
            int k = e.getKeyCode();
            if (k == KeyEvent.KEYCODE_DPAD_UP || k == KeyEvent.KEYCODE_CHANNEL_UP) {
                play(index - 1 + (k == KeyEvent.KEYCODE_CHANNEL_UP ? 2 : 0));
                return true;
            }
            if (k == KeyEvent.KEYCODE_DPAD_DOWN || k == KeyEvent.KEYCODE_CHANNEL_DOWN) {
                play(index + 1 - (k == KeyEvent.KEYCODE_CHANNEL_DOWN ? 2 : 0));
                return true;
            }
            if (k == KeyEvent.KEYCODE_DPAD_CENTER || k == KeyEvent.KEYCODE_ENTER || k == KeyEvent.KEYCODE_INFO) {
                showBanner();
                return true;
            }
            if (k >= KeyEvent.KEYCODE_0 && k <= KeyEvent.KEYCODE_9) {
                digits.append((char) ('0' + k - KeyEvent.KEYCODE_0));
                bannerNum.setText(digits);
                bannerName.setText("Kanal numarası...");
                bannerSub.setText("");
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
        if (dur != C.TIME_UNSET && dur > 0 && pos > dur - 60000) store.savePosition(current.url, 0);
        else if (pos > 30000) store.savePosition(current.url, pos);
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
            start(current.url);   // arka plandan dönünce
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
