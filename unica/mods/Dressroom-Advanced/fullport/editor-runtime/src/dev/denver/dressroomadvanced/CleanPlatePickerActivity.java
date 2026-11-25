package dev.denver.dressroomadvanced;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;

/** Hosts the document picker for an aligned, user-prepared clean plate. */
public final class CleanPlatePickerActivity extends Activity {
    private static final java.util.concurrent.ExecutorService importer =
            java.util.concurrent.Executors.newSingleThreadExecutor();
    private static final java.util.Set<String> active =
            java.util.concurrent.ConcurrentHashMap.newKeySet();
    private String token;
    private int expectedWidth, expectedHeight;
    private boolean importing;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        token = getIntent().getStringExtra("token");
        expectedWidth = getIntent().getIntExtra("expectedWidth", 0);
        expectedHeight = getIntent().getIntExtra("expectedHeight", 0);
        if (!CleanPlateFiles.valid(this, token) || expectedWidth <= 0
                || expectedHeight <= 0) { finish(); return; }
        if (state != null) {
            if (state.getBoolean("importing") && !active.contains(token))
                finishWithError("Clean plate import was interrupted. Choose the image again.");
            return;
        }
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT)
                .setType("image/*").addCategory(Intent.CATEGORY_OPENABLE);
        try { startActivityForResult(intent, 1); }
        catch (RuntimeException error) { finishWithError("No image picker is available"); }
    }

    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (request != 1) return;
        if (result != RESULT_OK || data == null || data.getData() == null) {
            CleanPlateFiles.complete(this, token, new Bundle()); finish(); return;
        }
        android.net.Uri selected = data.getData();
        importing = true;
        active.add(token);
        setContentView(new android.widget.ProgressBar(this));
        importer.execute(() -> {
            Bundle imported;
            try { imported = CleanPlateFiles.importPlate(getApplicationContext(), selected,
                    expectedWidth, expectedHeight); }
            catch (Exception error) {
                imported = new Bundle();
                imported.putString("error", error.getMessage() == null
                        ? "Could not load this clean plate" : error.getMessage());
            }
            CleanPlateFiles.complete(getApplicationContext(), token, imported);
            active.remove(token);
            runOnUiThread(this::finish);
        });
    }

    @Override protected void onSaveInstanceState(Bundle state) {
        state.putBoolean("importing", importing); super.onSaveInstanceState(state);
    }

    @Override protected void onResume() {
        super.onResume();
        if (token != null && CleanPlateFiles.result(this, token).getBoolean("done")) finish();
    }

    private void finishWithError(String message) {
        Bundle result = new Bundle(); result.putString("error", message);
        CleanPlateFiles.complete(this, token, result); finish();
    }
}
