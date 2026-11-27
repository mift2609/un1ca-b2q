// SPDX-License-Identifier: GPL-3.0-or-later
// Compile-only stub; the real class ships in SecSettings.
package com.android.settings.core;
import android.content.Context;
import androidx.preference.Preference;
import androidx.preference.PreferenceScreen;
public abstract class BasePreferenceController {
    public BasePreferenceController(Context context, String key) {}
    public abstract int getAvailabilityStatus();
    public void displayPreference(PreferenceScreen screen) {}
    public void updateState(Preference preference) {}
    public String getPreferenceKey() { return null; }
}
