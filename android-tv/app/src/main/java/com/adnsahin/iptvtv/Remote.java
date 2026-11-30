package com.adnsahin.iptvtv;

import android.view.KeyEvent;
import android.view.View;
import android.widget.EditText;

/** Kumanda yardımcıları. */
public final class Remote {
    private Remote() {
    }

    /**
     * Yazı alanındayken yukarı/aşağı tuşu bir sonraki öğeye geçsin.
     * Bazı TV'lerde yazı alanı yön tuşlarını yutar ve kumandayla alandan çıkılamaz.
     */
    public static void dpadExit(EditText... fields) {
        for (EditText f : fields) {
            f.setOnKeyListener((v, code, e) -> {
                if (e.getAction() != KeyEvent.ACTION_DOWN) return false;
                int dir = code == KeyEvent.KEYCODE_DPAD_DOWN ? View.FOCUS_DOWN : code == KeyEvent.KEYCODE_DPAD_UP ? View.FOCUS_UP : 0;
                if (dir == 0) return false;
                View next = v.focusSearch(dir);
                if (next != null) {
                    next.requestFocus();
                    return true;
                }
                return false;
            });
        }
    }

    public static boolean isOk(int code) {
        return code == KeyEvent.KEYCODE_DPAD_CENTER || code == KeyEvent.KEYCODE_ENTER
                || code == KeyEvent.KEYCODE_NUMPAD_ENTER || code == KeyEvent.KEYCODE_BUTTON_A;
    }
}
