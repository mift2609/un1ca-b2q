#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-or-later
"""Compile-time Samsung signatures only. Never package these classes in the APK."""
from pathlib import Path
import sys

SOURCES = {
    "com/samsung/android/lvmcommon/ai/AIDelegate.java": """package com.samsung.android.lvmcommon.ai;
public class AIDelegate {
 public abstract static class RequestContent {}
 public enum ERROR_TYPE { ERROR_TIMEOUT, ERROR_UNSUPPORTED_INPUT_CONTENTS, ERROR_WRONG_RESPONSE }
 public static class ResponseResult {
  public boolean isError;
  public static ResponseResult makeError(ERROR_TYPE type, String code, String message) { return null; }
 }
 public interface Callback {
  enum RESULT_CODE { DONE, ERROR, CANCEL, TIMEOUT }
  void onResponse(RESULT_CODE code, ResponseResult result);
 }
}
""",
    "com/samsung/android/connsource/connector/RequestCancellation.java": """package com.samsung.android.connsource.connector;
public final class RequestCancellation {
 public boolean attach(Runnable action) { return false; }
 public void detach(Runnable action) {}
 public boolean isCanceled() { return false; }
 public void cancel() {}
}
""",
    "com/samsung/android/connsource/direct/scs/vgm/VgmConnData.java": """package com.samsung.android.connsource.direct.scs.vgm;
import com.samsung.android.lvmcommon.ai.AIDelegate;
public final class VgmConnData {
 public Transfer transfer;
 public AIDelegate.RequestContent getRequestContent() { return null; }
 public interface Transfer {
  void prepare(Runnable check);
  AIDelegate.ResponseResult receive(java.io.InputStream video);
  void close(boolean success);
 }
}
""",
    "com/samsung/android/lvmmanager/ai/type/GenVideoOptions.java": """package com.samsung.android.lvmmanager.ai.type;
public final class GenVideoOptions {
 public GenVideoOptions(String aspect, Integer seconds) {}
 public String getAspectRatio() { return null; }
 public String getResolution() { return null; }
 public Integer getDurationSeconds() { return null; }
}
""",
    "com/samsung/android/lvmmanager/ai/type/GenVideoRequestContent.java": """package com.samsung.android.lvmmanager.ai.type;
import com.samsung.android.lvmcommon.ai.AIDelegate;
import android.graphics.Bitmap;
import java.util.List;
public final class GenVideoRequestContent extends AIDelegate.RequestContent {
 public enum Mode { PRESET, PROMPT }
 public Mode getMode() { return null; }
 public String getPrompt() { return null; }
 public String getStyle() { return null; }
 public GenVideoOptions getOptions() { return null; }
 public List<Bitmap> getImages() { return null; }
 public static GenVideoRequestContent forPreset(List<Bitmap> images, String preset, GenVideoOptions options, String directory) { return null; }
}
""",
}

if __name__ == "__main__":
    root = Path(sys.argv[1])
    for name, source in SOURCES.items():
        path = root / name
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_text(source)
