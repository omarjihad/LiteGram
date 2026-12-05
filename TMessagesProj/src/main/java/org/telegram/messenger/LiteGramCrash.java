package org.telegram.messenger;

import android.app.Activity;
import android.content.Context;

import org.telegram.ui.ActionBar.AlertDialog;

import java.io.File;
import java.io.FileOutputStream;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.charset.StandardCharsets;

/** LiteGram: keeps the last crash so it can be shown (and copied) on the next launch. */
public class LiteGramCrash {

    private static boolean installed;

    private static File file(Context c) {
        return new File(c.getFilesDir(), "litegram_last_crash.txt");
    }

    public static void install(Context context) {
        if (installed || context == null) return;
        installed = true;
        final Context app = context.getApplicationContext() != null ? context.getApplicationContext() : context;
        final Thread.UncaughtExceptionHandler past = Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler((thread, e) -> {
            try {
                StringWriter sw = new StringWriter();
                PrintWriter pw = new PrintWriter(sw);
                pw.println("LiteGram build " + BuildVars.LITEGRAM_BUILD + " / " + android.os.Build.MODEL + " / Android " + android.os.Build.VERSION.RELEASE);
                pw.println("thread: " + thread.getName());
                e.printStackTrace(pw);
                pw.flush();
                String text = sw.toString();
                if (text.length() > 6000) text = text.substring(0, 6000);
                try (FileOutputStream fos = new FileOutputStream(file(app))) {
                    fos.write(text.getBytes(StandardCharsets.UTF_8));
                }
            } catch (Throwable ignore) {
            }
            if (past != null) {
                past.uncaughtException(thread, e);
            }
        });
    }

    public static void showIfCrashed(Activity activity) {
        if (activity == null) return;
        try {
            File f = file(activity);
            if (!f.exists()) return;
            byte[] data = new byte[(int) Math.min(f.length(), 8000)];
            try (java.io.FileInputStream in = new java.io.FileInputStream(f)) {
                int n = in.read(data);
                if (n <= 0) return;
            }
            f.delete();
            final String text = new String(data, StandardCharsets.UTF_8).trim();
            new AlertDialog.Builder(activity)
                    .setTitle("LiteGram انغلق فجأة")
                    .setMessage("انسخ التقرير ودزه حتى ينصلح الخطأ:\n\n" + text)
                    .setPositiveButton("نسخ التقرير", (d, w) -> AndroidUtilities.addToClipboard(text))
                    .setNegativeButton("سد", null)
                    .show();
        } catch (Throwable ignore) {
        }
    }
}
