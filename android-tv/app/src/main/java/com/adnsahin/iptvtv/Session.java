package com.adnsahin.iptvtv;

import java.util.ArrayList;
import java.util.List;

/** Oynatıcıya verilen liste (kanal geçişi ve sonraki bölüm için). */
public final class Session {
    public static List<Item> list = new ArrayList<>();
    public static int index;
    public static String title = "";

    private Session() {
    }
}
