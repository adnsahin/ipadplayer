package com.adnsahin.iptvtv;

import java.util.ArrayList;
import java.util.List;

/** Ekranlar arası paylaşılan seçim (oynatıcı listesi, açık dizi). */
public final class Session {
    public static List<Item> list = new ArrayList<>();
    public static int index;
    public static String title = "";
    public static Item show;   // bölümleri açılan dizi

    private Session() {
    }
}
