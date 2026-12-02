package com.adnsahin.iptvtv;

import android.content.Context;
import android.net.Uri;

import androidx.media3.common.MediaItem;
import androidx.media3.common.MimeTypes;
import androidx.media3.datasource.DefaultHttpDataSource;
import androidx.media3.exoplayer.DefaultLoadControl;
import androidx.media3.exoplayer.DefaultRenderersFactory;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory;
import androidx.media3.extractor.DefaultExtractorsFactory;
import androidx.media3.extractor.ts.DefaultTsPayloadReaderFactory;

/** Tam ekran oynatıcı ve kanal önizlemesi için ortak ExoPlayer kurulumu. */
public final class PlayerFactory {
    private PlayerFactory() {
    }

    public static ExoPlayer create(Context ctx, Store store, boolean preview) {
        DefaultHttpDataSource.Factory http = new DefaultHttpDataSource.Factory()
                .setUserAgent(Repo.UA)
                .setAllowCrossProtocolRedirects(true)
                .setConnectTimeoutMs(15000)
                .setReadTimeoutMs(30000);
        // IPTV TS akışları için: anahtar kare beklemeden başla, erişim birimlerini kendin bul
        DefaultExtractorsFactory extractors = new DefaultExtractorsFactory()
                .setTsExtractorFlags(DefaultTsPayloadReaderFactory.FLAG_ALLOW_NON_IDR_KEYFRAMES
                        | DefaultTsPayloadReaderFactory.FLAG_DETECT_ACCESS_UNITS);
        // Ön bellek ayarı: takılan yayınlarda büyütmek akıcılığı artırır, açılışı biraz geciktirir
        // Canlı TS yayını sunucudan gerçek zamanlı akar; oynatma başladıktan sonra tampon pek büyümez.
        // Bu yüzden başlamadan ve özellikle bir takılmadan sonra yeterince biriktirmek duraksamayı azaltır.
        int level = preview ? 0 : store.getInt(Store.BUFFER, 1);
        int min = level == 0 ? 15000 : level == 1 ? 30000 : 50000;
        int max = level == 0 ? 40000 : level == 1 ? 80000 : 150000;
        int start = preview ? 1500 : level == 0 ? 2500 : level == 1 ? 4000 : 7000;
        int rebuffer = preview ? 3000 : level == 0 ? 5000 : level == 1 ? 9000 : 15000;
        DefaultLoadControl load = new DefaultLoadControl.Builder()
                .setBufferDurationsMs(min, max, start, rebuffer)
                .setPrioritizeTimeOverSizeThresholds(true)
                .build();
        DefaultRenderersFactory renderers = new DefaultRenderersFactory(ctx)
                .setEnableDecoderFallback(true)
                // geç kalan karede sesi beklemek yerine akıcı devam et
                .setAllowedVideoJoiningTimeMs(2000);
        ExoPlayer p = new ExoPlayer.Builder(ctx, renderers)
                .setMediaSourceFactory(new DefaultMediaSourceFactory(http, extractors))
                .setLoadControl(load)
                .build();
        // Türkçe dublaj ve Türkçe altyazı varsa kendiliğinden seçilsin (menüden değiştirilebilir)
        p.setTrackSelectionParameters(p.getTrackSelectionParameters().buildUpon()
                .setPreferredAudioLanguages("tr", "tur")
                .setPreferredTextLanguages("tr", "tur")
                .build());
        return p;
    }

    /** Canlı yayında ayara göre TS ya da HLS adresi. */
    public static String liveUrl(Store store, String url) {
        if (store.getBool(Store.LIVE_HLS) && url.endsWith(".ts")) return url.substring(0, url.length() - 3) + ".m3u8";
        return url;
    }

    public static MediaItem mediaItem(String url, boolean live) {
        MediaItem.Builder mi = new MediaItem.Builder().setUri(Uri.parse(url));
        if (url.contains(".m3u8")) mi.setMimeType(MimeTypes.APPLICATION_M3U8);
        // canlıda hız oynatma (0.97x-1.03x) kapalı: bazı TV kutularında sesi/görüntüyü tekletiyor
        if (live) mi.setLiveConfiguration(new MediaItem.LiveConfiguration.Builder().setTargetOffsetMs(10000)
                .setMinPlaybackSpeed(1f).setMaxPlaybackSpeed(1f).build());
        return mi.build();
    }
}
