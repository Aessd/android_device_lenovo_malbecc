/*
 * Copyright (C) 2026 hirero-exists <hirerokazuoa@gmail.com>
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 *
 * Compatible with GNU General Public License, Version 2.0 (GPLv2) or later
 * pursuant to Section 3.3 of the Mozilla Public License, v. 2.0.
 */
package com.lenovo.parts;

import android.app.LocaleManager;
import android.content.Context;
import android.os.Build;
import android.os.LocaleList;
import java.util.Locale;

/** Per-app language selection backed by the framework locale manager. */
final class AppLanguage {
    static final String SYSTEM = "system";
    static final String ENGLISH = "en";
    static final String CHINESE = "zh-CN";

    private AppLanguage() {
    }

    static boolean isSupported() {
        return Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU;
    }

    static String selection(Context context) {
        if (!isSupported()) return SYSTEM;
        LocaleManager manager = context.getSystemService(LocaleManager.class);
        if (manager == null) return SYSTEM;
        LocaleList locales = manager.getApplicationLocales();
        if (locales.isEmpty()) return SYSTEM;
        return "zh".equals(locales.get(0).getLanguage()) ? CHINESE : ENGLISH;
    }

    static boolean set(Context context, String value) {
        if (!isSupported()) return false;
        LocaleManager manager = context.getSystemService(LocaleManager.class);
        if (manager == null) return false;
        LocaleList locales = SYSTEM.equals(value) || value == null || value.isEmpty()
                ? LocaleList.getEmptyLocaleList() : LocaleList.forLanguageTags(value);
        try {
            manager.setApplicationLocales(locales);
            return true;
        } catch (RuntimeException e) {
            return false;
        }
    }
}
