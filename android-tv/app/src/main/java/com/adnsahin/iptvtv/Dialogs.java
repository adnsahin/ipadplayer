package com.adnsahin.iptvtv;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.text.InputType;
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.List;

/** Ortak pencereler: yayın akışı / geriye dönük izleme ve PIN sorma. */
public final class Dialogs {
    private Dialogs() {
    }

    /**
     * Kanalın yayın akışı. Kanalda arşiv varsa geçmiş programlar "⏪" ile işaretlenir
     * ve seçilince geriye dönük (catch-up) oynatılır.
     */
    public static void guide(Activity a, Repo repo, Item ch, boolean catchupOnly) {
        Toast.makeText(a, "Yayın akışı yükleniyor...", Toast.LENGTH_SHORT).show();
        repo.dayEpg(ch, new Repo.Cb<List<Repo.Prog>>() {
            @Override
            public void ok(List<Repo.Prog> all) {
                final List<Repo.Prog> l = new ArrayList<>();
                for (Repo.Prog p : all) if (!catchupOnly || (p.isPast() && ch.archive > 0)) l.add(p);
                if (l.isEmpty()) {
                    Toast.makeText(a, catchupOnly ? "Bu kanalda geriye dönük izlenebilecek program yok." : "Yayın akışı bilgisi yok.", Toast.LENGTH_LONG).show();
                    return;
                }
                String[] rows = new String[l.size()];
                int sel = 0;
                String lastDay = "";
                for (int i = 0; i < l.size(); i++) {
                    Repo.Prog p = l.get(i);
                    String day = android.text.format.DateFormat.format("dd.MM", p.start).toString();
                    String mark = p.isNow() ? "▶  " : p.isPast() && ch.archive > 0 ? "⏪  " : "     ";
                    rows[i] = mark + (day.equals(lastDay) ? "" : day + "  ") + android.text.format.DateFormat.format("HH:mm", p.start) + "   " + p.title;
                    lastDay = day;
                    if (p.isNow() || (catchupOnly && p.isPast())) sel = i;
                }
                AlertDialog d = new AlertDialog.Builder(a, MainActivity.DIALOG_THEME)
                        .setTitle(ch.name + (catchupOnly ? " · Geriye dönük izle" : " · Yayın akışı"))
                        .setItems(rows, (dlg, w) -> {
                            Repo.Prog p = l.get(w);
                            if (p.isPast() && ch.archive > 0) playCatchup(a, repo, ch, p);
                            else if (!p.desc.isEmpty()) {
                                new AlertDialog.Builder(a, MainActivity.DIALOG_THEME)
                                        .setTitle(p.title).setMessage(p.time() + "\n\n" + p.desc)
                                        .setPositiveButton("Tamam", null).show();
                            }
                        })
                        .setNegativeButton("Kapat", null)
                        .create();
                d.show();
                final int s = sel;
                d.getListView().post(() -> d.getListView().setSelection(s));
            }

            @Override
            public void fail(String m) {
                Toast.makeText(a, m, Toast.LENGTH_LONG).show();
            }
        });
    }

    private static void playCatchup(Activity a, Repo repo, Item ch, Repo.Prog p) {
        Item c = new Item();
        c.kind = Item.VOD;   // ileri/geri sarılabilir kayıt gibi oynatılır
        c.ext = "ts";
        c.url = repo.timeshiftUrl(ch, p);
        c.name = ch.name + " · " + p.title;
        c.logo = ch.logo;
        c.group = android.text.format.DateFormat.format("dd.MM HH:mm", p.start) + " (geriye dönük)";
        List<Item> l = new ArrayList<>();
        l.add(c);
        Session.list = l;
        Session.index = 0;
        Session.title = ch.name;
        a.startActivity(new Intent(a, PlayerActivity.class));
    }

    /** PIN sor; doğruysa onOk çalışır. */
    public static void pin(Activity a, Store store, String title, Runnable onOk) {
        EditText f = new EditText(a);
        f.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_VARIATION_PASSWORD);
        f.setImeOptions(EditorInfo.IME_ACTION_DONE);
        f.setHint("PIN (ilk PIN: 0000)");
        int pad = (int) (20 * a.getResources().getDisplayMetrics().density);
        f.setPadding(pad, pad / 2, pad, pad / 2);
        AlertDialog d = new AlertDialog.Builder(a, MainActivity.DIALOG_THEME)
                .setTitle(title)
                .setView(f)
                .setPositiveButton("Tamam", null)
                .setNegativeButton("Vazgeç", null)
                .create();
        Runnable check = () -> {
            if (f.getText().toString().equals(store.pin())) {
                d.dismiss();
                onOk.run();
            } else {
                f.setText("");
                f.setError("PIN yanlış");
            }
        };
        d.setOnShowListener(x -> d.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> check.run()));
        f.setOnEditorActionListener((v, id, e) -> {
            check.run();
            return true;
        });
        d.show();
        f.requestFocus();
    }
}
