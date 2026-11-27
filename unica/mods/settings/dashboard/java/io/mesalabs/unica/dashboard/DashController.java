// SPDX-License-Identifier: GPL-3.0-or-later
package io.mesalabs.unica.dashboard;

import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.view.View;
import androidx.preference.Preference;
import androidx.preference.PreferenceScreen;
import com.android.settings.core.BasePreferenceController;
import com.android.settingslib.widget.LayoutPreference;
import com.samsung.android.settings.cube.ControlResult;
import com.samsung.android.settings.cube.ControlValue;
import com.samsung.android.settings.cube.Controllable;
import java.util.ArrayList;
import java.util.List;

/**
 * Base for the dashboard's LayoutPreference controllers. The Samsung "cube"
 * methods mirror the defaults existing UN1CA BasePreferenceController
 * subclasses compile to, so search, slices and routines see a plain row.
 */
public abstract class DashController extends BasePreferenceController {
    protected final Context context;

    protected DashController(Context context, String key) {
        super(context, key);
        this.context = context;
    }

    @Override public int getAvailabilityStatus() { return 0; }

    /** The inflated layout of this controller's LayoutPreference, or null. */
    protected final View root(PreferenceScreen screen) {
        Preference preference = screen == null ? null : screen.findPreference(getPreferenceKey());
        return preference instanceof LayoutPreference ? ((LayoutPreference) preference).mRootView : null;
    }

    public Class getBackgroundWorkerClass() { return null; }
    public List getBackupKeys() { return new ArrayList(); }
    public IntentFilter getIntentFilter() { return null; }
    public Intent getLaunchIntent() { return null; }
    public int getSliceHighlightMenuRes() { return 0; }
    public String getStatusText() { return null; }
    public ControlValue getValue() { return null; }
    public boolean hasAsyncUpdate() { return false; }
    public void ignoreUserInteraction() {}
    public boolean isControllable() { return false; }
    public boolean isPublicSlice() { return false; }
    public boolean isSliceable() { return false; }
    public Controllable.ControllableType needUserInteraction(Object value) {
        return Controllable.ControllableType.NO_INTERACTION;
    }
    public boolean runDefaultAction() { return false; }
    public ControlResult setValue(ControlValue value) { return null; }
    public boolean useDynamicSliceSummary() { return false; }
}
