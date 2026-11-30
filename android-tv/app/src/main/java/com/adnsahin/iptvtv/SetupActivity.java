package com.adnsahin.iptvtv;

import android.app.Activity;
import android.os.Bundle;
import android.view.View;
import android.widget.EditText;
import android.widget.TextView;

/** Hesap girişi: Xtream (sunucu/kullanıcı/şifre) ya da M3U adresi. */
public class SetupActivity extends Activity {
    private Store store;
    private boolean xt = true;
    private EditText server, user, pass, m3u;
    private TextView tabXt, tabM3u, status, save;
    private View paneXt;
    private boolean busy;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        setContentView(R.layout.activity_setup);
        store = new Store(this);
        server = findViewById(R.id.server);
        user = findViewById(R.id.user);
        pass = findViewById(R.id.pass);
        m3u = findViewById(R.id.m3u);
        tabXt = findViewById(R.id.tabXt);
        tabM3u = findViewById(R.id.tabM3u);
        status = findViewById(R.id.setupStatus);
        save = findViewById(R.id.save);
        paneXt = findViewById(R.id.paneXt);

        Store.Account a = store.account();
        if (a != null) {
            server.setText(a.server);
            user.setText(a.user);
            pass.setText(a.pass);
            m3u.setText(a.m3u);
            xt = !"m3u".equals(a.type);
        }
        tabXt.setOnClickListener(v -> setTab(true));
        tabM3u.setOnClickListener(v -> setTab(false));
        save.setOnClickListener(v -> save());
        setTab(xt);
        (xt ? server : m3u).requestFocus();
    }

    private void setTab(boolean isXt) {
        xt = isXt;
        tabXt.setSelected(isXt);
        tabM3u.setSelected(!isXt);
        paneXt.setVisibility(isXt ? View.VISIBLE : View.GONE);
        m3u.setVisibility(isXt ? View.GONE : View.VISIBLE);
    }

    private void save() {
        if (busy) return;
        Store.Account a = new Store.Account();
        if (xt) {
            a.type = "xt";
            a.server = server.getText().toString().trim();
            a.user = user.getText().toString().trim();
            a.pass = pass.getText().toString().trim();
            if (!a.server.matches("(?i)^https?://.+")) a.server = "http://" + a.server;
            if (a.server.length() < 10 || a.user.isEmpty()) {
                status.setText("Sunucu adresi ve kullanıcı adı gerekli.");
                return;
            }
        } else {
            String u = m3u.getText().toString().trim();
            if (!u.matches("(?i)^https?://.+")) {
                status.setText("Adres http:// ile başlamalı.");
                return;
            }
            Store.Account conv = Repo.fromM3uUrl(u);   // get.php adresi → Xtream (film/dizi de gelir)
            if (conv != null) a = conv;
            else {
                a.type = "m3u";
                a.m3u = u;
            }
        }
        final Store.Account acc = a;
        busy = true;
        status.setText("Bağlanılıyor...");
        Repo repo = new Repo(this, acc);
        repo.clearCache();
        if ("m3u".equals(acc.type)) {   // düz M3U: kaydet, liste ana ekranda yüklenecek
            store.saveAccount(acc);
            finish();
            return;
        }
        repo.login(new Repo.Cb<String>() {
            @Override
            public void ok(String info) {
                store.saveAccount(acc);
                status.setText("Bağlandı. " + info);
                save.postDelayed(SetupActivity.this::finish, 700);
            }

            @Override
            public void fail(String msg) {
                busy = false;
                status.setText(msg);
            }
        });
    }

    @Override
    public void onBackPressed() {
        if (store.account() == null) finishAffinity();   // hesap yokken geri: uygulamadan çık
        else super.onBackPressed();
    }
}
