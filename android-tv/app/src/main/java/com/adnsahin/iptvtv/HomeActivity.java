package com.adnsahin.iptvtv;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.os.Bundle;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONObject;

import java.util.List;

/** Ana sayfa: Canlı TV, Filmler, Diziler, Hesap, Liste değiştir, Ayarlar, Yenile, Çıkış. */
public class HomeActivity extends Activity {
    private Store store;
    private String shownFor = "";
    private JSONObject userInfo;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        setContentView(R.layout.activity_home);
        store = new Store(this);

        findViewById(R.id.tileLive).setOnClickListener(v -> browse(Item.LIVE));
        findViewById(R.id.tileVod).setOnClickListener(v -> browse(Item.VOD));
        findViewById(R.id.tileSeries).setOnClickListener(v -> browse(Item.SERIES));
        findViewById(R.id.tileAccount).setOnClickListener(v -> accountInfo());
        findViewById(R.id.tileSwitch).setOnClickListener(v -> switchAccount());
        findViewById(R.id.btnSettings).setOnClickListener(v -> startActivity(new Intent(this, SettingsActivity.class)));
        findViewById(R.id.btnRefresh).setOnClickListener(v -> {
            Store.Account a = store.account();
            if (a != null) new Repo(this, a).clearCache();
            store.setInt("reload", store.getInt("reload", 0) + 1);
            Toast.makeText(this, "Listeler sunucudan yeniden indirilecek", Toast.LENGTH_SHORT).show();
            shownFor = "";
            onResume();
        });
        findViewById(R.id.btnExit).setOnClickListener(v -> finish());
        try {
            ((TextView) findViewById(R.id.version)).setText("v" + getPackageManager().getPackageInfo(getPackageName(), 0).versionName);
        } catch (Exception ignored) {
        }
        findViewById(R.id.tileLive).requestFocus();
    }

    @Override
    protected void onResume() {
        super.onResume();
        Store.Account acc = store.account();
        if (acc == null) {
            startActivity(new Intent(this, SetupActivity.class));
            return;
        }
        ((TextView) findViewById(R.id.accountName)).setText("👤  " + acc.label());
        String stamp = acc.id + acc.server + acc.user + acc.m3u;
        if (stamp.equals(shownFor)) return;
        shownFor = stamp;
        TextView exp = findViewById(R.id.expiry);
        exp.setText("");
        userInfo = null;
        if (!acc.isXtream()) return;
        new Repo(this, acc).userInfo(new Repo.Cb<JSONObject>() {
            @Override
            public void ok(JSONObject u) {
                userInfo = u;
                long e = u.optLong("exp_date", 0);
                exp.setText(e > 0 ? "Hesabın süresi doluyor: " + android.text.format.DateFormat.format("yyyy-MM-dd", e * 1000)
                        : "Süresiz hesap");
            }

            @Override
            public void fail(String m) {
                exp.setText(m);
            }
        });
    }

    private void browse(int mode) {
        startActivity(new Intent(this, MainActivity.class).putExtra("mode", mode));
    }

    private void accountInfo() {
        Store.Account a = store.account();
        if (a == null) return;
        StringBuilder s = new StringBuilder();
        s.append("Hesap:  ").append(a.label()).append('\n');
        if (a.isXtream()) {
            s.append("Sunucu:  ").append(a.base()).append('\n');
            s.append("Kullanıcı:  ").append(a.user).append('\n');
        } else {
            s.append("M3U listesi\n");
        }
        if (userInfo != null) {
            s.append("Durum:  ").append("Active".equalsIgnoreCase(userInfo.optString("status")) ? "Aktif" : userInfo.optString("status")).append('\n');
            long e = userInfo.optLong("exp_date", 0);
            s.append("Bitiş tarihi:  ").append(e > 0 ? android.text.format.DateFormat.format("yyyy-MM-dd", e * 1000) : "Süresiz").append('\n');
            long c = userInfo.optLong("created_at", 0);
            if (c > 0) s.append("Oluşturulma:  ").append(android.text.format.DateFormat.format("yyyy-MM-dd", c * 1000)).append('\n');
            s.append("Bağlantı:  ").append(userInfo.optString("active_cons", "0")).append(" / ")
                    .append(userInfo.optString("max_connections", "?")).append(" (açık / izin verilen)");
        }
        new AlertDialog.Builder(this, MainActivity.DIALOG_THEME)
                .setTitle("Hesap")
                .setMessage(s)
                .setPositiveButton("Tamam", null)
                .show();
    }

    private void switchAccount() {
        final List<Store.Account> accs = store.accounts();
        Store.Account active = store.account();
        String[] rows = new String[accs.size() + 1];
        for (int i = 0; i < accs.size(); i++) {
            rows[i] = (active != null && accs.get(i).id.equals(active.id) ? "✓  " : "     ") + accs.get(i).label();
        }
        rows[accs.size()] = "➕  Yeni liste ekle";
        new AlertDialog.Builder(this, MainActivity.DIALOG_THEME)
                .setTitle("Liste değiştir")
                .setItems(rows, (d, w) -> {
                    if (w == accs.size()) startActivity(new Intent(this, SetupActivity.class));
                    else {
                        store.setActive(accs.get(w).id);
                        onResume();
                    }
                })
                .show();
    }
}
