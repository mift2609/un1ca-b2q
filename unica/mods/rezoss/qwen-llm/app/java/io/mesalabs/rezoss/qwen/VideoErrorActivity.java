// SPDX-License-Identifier: GPL-3.0-or-later
package io.mesalabs.rezoss.qwen;

import android.app.Activity;
import android.app.AlertDialog;
import android.os.Bundle;

/** Persistent, permission-protected presentation of the bridge's sanitized error. */
public final class VideoErrorActivity extends Activity {
    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        String message=getIntent().getStringExtra("message");
        if(message==null||message.trim().isEmpty())message="Video generation failed";
        if(message.length()>1000)message=message.substring(0,1000);
        AlertDialog dialog=new AlertDialog.Builder(this)
            .setTitle("Video generation failed").setMessage(message)
            .setPositiveButton(android.R.string.ok,(d,w)->finish())
            .setCancelable(false).create();
        dialog.setCanceledOnTouchOutside(false);
        dialog.show();
    }
    @Override public void onBackPressed() { /* Acknowledge using OK. */ }
}
