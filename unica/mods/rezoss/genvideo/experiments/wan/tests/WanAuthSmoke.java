/* SPDX-License-Identifier: GPL-3.0-or-later */
import android.content.Context;
import android.content.ContextWrapper;
import java.io.File;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.net.HttpURLConnection;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

/** Fake test token only. Does not connect or submit a request. */
public final class WanAuthSmoke {
    public static void main(String[] args) throws Exception {
        File directory = new File(args[0]);
        if (!directory.mkdir()) throw new AssertionError("Use a new test directory");
        Context context = new ContextWrapper(null) {
            public Context getApplicationContext() { return this; }
            public File getFilesDir() { return directory; }
        };
        Class<?> type = Class.forName("com.unica.genvideo.WanVideoClient$Job");
        Constructor<?> constructor = type.getDeclaredConstructors()[0];
        constructor.setAccessible(true);
        Object job = constructor.newInstance(new Object(), null, null, null, null, context);
        Method load = type.getDeclaredMethod("loadToken"); load.setAccessible(true);
        if (load.invoke(job) != null) throw new AssertionError("Missing token should allow anonymous access");
        File token = new File(directory, "unica_wan_hf_token");
        Files.write(token.toPath(), "hf_FAKELOCALTEST1234567890\n".getBytes(StandardCharsets.UTF_8));
        String value = (String) load.invoke(job);
        if (!"hf_FAKELOCALTEST1234567890".equals(value)) throw new AssertionError("Token parsing failed");
        Field field = type.getDeclaredField("token"); field.setAccessible(true); field.set(job, value);
        Field deadline = type.getDeclaredField("deadline"); deadline.setAccessible(true); deadline.setLong(job, Long.MAX_VALUE);
        Field cancellation = type.getDeclaredField("cancellation"); cancellation.setAccessible(true);
        cancellation.set(job, Class.forName("com.samsung.android.connsource.connector.RequestCancellation").getConstructor().newInstance());
        Method open = type.getDeclaredMethod("open", String.class); open.setAccessible(true);
        for (String path : new String[]{"/gradio_api/call/v2/generate_video", "/gradio_api/call/generate_video/fake"}) {
            HttpURLConnection connection = (HttpURLConnection) open.invoke(job, path);
            if (!"Bearer hf_FAKELOCALTEST1234567890".equals(connection.getRequestProperty("Authorization")))
                throw new AssertionError("Missing authentication header");
            if (connection.getInstanceFollowRedirects()) throw new AssertionError("Redirect forwarding should be disabled");
            connection.disconnect();
        }
        Files.write(token.toPath(), "invalid\r\nheader".getBytes(StandardCharsets.UTF_8));
        try { load.invoke(job); throw new AssertionError("Invalid token accepted"); }
        catch (java.lang.reflect.InvocationTargetException expected) {
            if (!(expected.getCause() instanceof java.io.IOException)) throw expected;
        }
        Files.write(token.toPath(), new byte[600]);
        try { load.invoke(job); throw new AssertionError("Oversized token accepted"); }
        catch (java.lang.reflect.InvocationTargetException expected) {
            if (!(expected.getCause() instanceof java.io.IOException)) throw expected;
        }
        Files.delete(token.toPath()); Files.delete(directory.toPath());
        System.out.println("PASS anonymous mode, private token parsing, both Authorization headers, redirects disabled, invalid and oversized token rejection. No network request made.");
    }
}
