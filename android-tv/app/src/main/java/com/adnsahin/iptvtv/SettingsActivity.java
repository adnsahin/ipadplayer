package com.adnsahin.iptvtv;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.util.List;

/** Hesaplar (seç / düzenle / sil / ekle) ve oynatıcı ayarları. */
public class SettingsActivity extends Activity {
    private static final String[] BUFFER = {"Normal (hızlı açılış)", "Büyük (önerilen)", "Çok büyük (takılan yayınlar için)"};
    private static final String[] ASPECT = {"Sığdır", "Ekranı doldur", "Yakınlaştır"};

    private Store store;
    private LinearLayout accounts;
    private TextView setBuffer, setFormat, setAspect, setDirect;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        setContentView(R.layout.activity_settings);
        store = new Store(this);
        accounts = findViewById(R.id.accounts);
        setBuffer = findViewById(R.id.setBuffer);
        setFormat = findViewById(R.id.setFormat);
        setAspect = findViewById(R.id.setAspect);
        setDirect = findViewById(R.id.setDirect);

        findViewById(R.id.addAccount).setOnClickListener(v -> startActivity(new Intent(this, SetupActivity.class)));
        setBuffer.setOnClickListener(v -> {
            store.setInt(Store.BUFFER, (store.getInt(Store.BUFFER, 1) + 1) % 3);
            render();
        });
        setFormat.setOnClickListener(v -> {
            store.setBool(Store.LIVE_HLS, !store.getBool(Store.LIVE_HLS));
            render();
        });
        setAspect.setOnClickListener(v -> {
            store.setInt(Store.ASPECT, (store.getInt(Store.ASPECT, 0) + 1) % 3);
            render();
        });
        setDirect.setOnClickListener(v -> {
            store.setBool(Store.DIRECT, !store.getBool(Store.DIRECT));
            render();
        });
        findViewById(R.id.refresh).setOnClickListener(v -> {
            Store.Account a = store.account();
            if (a != null) new Repo(this, a).clearCache();
            store.setInt("reload", store.getInt("reload", 0) + 1);   // ana ekran listeleri yeniden yüklesin
            Toast.makeText(this, "Listeler ana ekrana dönünce yeniden indirilecek", Toast.LENGTH_LONG).show();
            Intent i = new Intent(this, MainActivity.class);
            i.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(i);
            finish();
        });
        try {
            ((TextView) findViewById(R.id.version)).setText("IPTV Player " +
                    getPackageManager().getPackageInfo(getPackageName(), 0).versionName);
        } catch (Exception ignored) {
        }
        findViewById(R.id.addAccount).requestFocus();
    }

    @Override
    protected void onResume() {
        super.onResume();
        render();
    }

    private void render() {
        setBuffer.setText("Ön bellek:  " + BUFFER[store.getInt(Store.BUFFER, 1)] +
                "\nYayın takılıyorsa büyütün; kanal biraz geç açılır");
        setFormat.setText("Canlı yayın biçimi:  " + (store.getBool(Store.LIVE_HLS) ? "HLS (m3u8)" : "MPEG-TS (önerilen)") +
                "\nBir kanal açılmıyor ya da takılıyorsa diğerini deneyin");
        setAspect.setText("Görüntü oranı:  " + ASPECT[store.getInt(Store.ASPECT, 0)]);
        setDirect.setText("Kanala tıklayınca:  " + (store.getBool(Store.DIRECT) ? "Doğrudan tam ekran" : "Önce önizleme, tekrar tıklayınca tam ekran"));

        accounts.removeAllViews();
        List<Store.Account> list = store.accounts();
        Store.Account active = store.account();
        for (Store.Account a : list) {
            TextView row = (TextView) LayoutInflater.from(this).inflate(R.layout.setting_row, accounts, false);
            boolean on = active != null && a.id.equals(active.id);
            row.setText((on ? "✓  " : "👤  ") + a.label() + "\n" + (a.isXtream() ? "Xtream · " + a.base() : "M3U listesi"));
            row.setOnClickListener(v -> accountMenu(a));
            accounts.addView(row);
        }
    }

    private void accountMenu(Store.Account a) {
        new AlertDialog.Builder(this, MainActivity.DIALOG_THEME)
                .setTitle(a.label())
                .setItems(new String[]{"✓  Bu hesabı kullan", "✎  Düzenle", "🗑  Sil"}, (d, w) -> {
                    if (w == 0) {
                        store.setActive(a.id);
                        finish();
                    } else if (w == 1) {
                        startActivity(new Intent(this, SetupActivity.class).putExtra("id", a.id));
                    } else {
                        new AlertDialog.Builder(this, MainActivity.DIALOG_THEME)
                                .setTitle("Hesap silinsin mi?")
                                .setMessage(a.label())
                                .setPositiveButton("Sil", (x, y) -> {
                                    new Repo(this, a).clearCache();
                                    store.deleteAccount(a.id);
                                    render();
                                })
                                .setNegativeButton("Vazgeç", null)
                                .show();
                    }
                })
                .show();
    }
}
