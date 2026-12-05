package org.telegram.messenger;

import android.app.Activity;
import android.media.MediaCodec;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.widget.Toast;

import org.telegram.ui.ActionBar.AlertDialog;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.ShortBuffer;
import java.nio.charset.StandardCharsets;

/** LiteGram: free on-device voice message to text (whisper.cpp, model downloaded once). */
public class LiteGramWhisper {

    private static final String MODEL_NAME = "ggml-base-q5_1.bin";
    private static final String MODEL_URL = "https://huggingface.co/ggerganov/whisper.cpp/resolve/main/" + MODEL_NAME;
    private static boolean loaded;
    private static volatile boolean busy;

    private static native byte[] nativeTranscribe(String modelPath, float[] pcm16k, String lang, int threads);

    private static boolean load() {
        if (loaded) return true;
        try {
            System.loadLibrary("litewhisper");
            loaded = true;
        } catch (Throwable e) {
            FileLog.e(e);
        }
        return loaded;
    }

    private static File modelFile() {
        File dir = new File(ApplicationLoader.applicationContext.getFilesDir(), "whisper");
        dir.mkdirs();
        return new File(dir, MODEL_NAME);
    }

    public static void transcribe(Activity activity, int account, MessageObject m) {
        if (activity == null || m == null) return;
        if (busy) {
            toast("بعده يحول بصمة ثانية، انتظر شوية");
            return;
        }
        File audio = LiteGramTools.localFile(account, m);
        if (audio == null) {
            toast("شغل البصمة مرة حتى تنزل، وبعدين جرب");
            return;
        }
        if (!load()) {
            toast("الميزة ما متوفرة بهاي النسخة");
            return;
        }
        File model = modelFile();
        if (!model.exists() || model.length() < 1000000) {
            new AlertDialog.Builder(activity)
                    .setTitle("تحويل البصمة لنص")
                    .setMessage("أول مرة لازم ينزل نموذج التحويل (تقريباً 57 MB) ويبقى على جهازك، وبعدها كل شي يشتغل بدون نت.")
                    .setPositiveButton("تنزيل", (d, w) -> downloadModel(activity, () -> run(activity, audio)))
                    .setNegativeButton("إلغاء", null)
                    .show();
            return;
        }
        run(activity, audio);
    }

    private static void run(Activity activity, File audio) {
        busy = true;
        AlertDialog progress = new AlertDialog(activity, AlertDialog.ALERT_TYPE_SPINNER);
        progress.setCanCancel(false);
        progress.show();
        new Thread(() -> {
            String text = null;
            try {
                float[] pcm = decodeTo16kMono(audio);
                if (pcm != null && pcm.length > 1600) {
                    int threads = Math.max(2, Math.min(6, Runtime.getRuntime().availableProcessors() - 2));
                    byte[] out = nativeTranscribe(modelFile().getAbsolutePath(), pcm, "auto", threads);
                    if (out != null) text = new String(out, StandardCharsets.UTF_8).trim();
                }
            } catch (Throwable e) {
                FileLog.e(e);
            }
            final String result = text;
            AndroidUtilities.runOnUIThread(() -> {
                busy = false;
                try {
                    progress.dismiss();
                } catch (Throwable ignore) {
                }
                if (result == null || result.isEmpty()) {
                    toast("ما كدرت أحول البصمة");
                } else {
                    LiteGramTools.showCopyable(activity, "نص البصمة", result);
                }
            });
        }, "LiteGramWhisper").start();
    }

    private static void downloadModel(Activity activity, Runnable then) {
        AlertDialog progress = new AlertDialog(activity, AlertDialog.ALERT_TYPE_LOADING);
        progress.setTitle("دا ينزل نموذج التحويل");
        progress.setMessage("…");
        progress.setCanCancel(false);
        progress.show();
        new Thread(() -> {
            boolean ok = false;
            File tmp = new File(modelFile().getAbsolutePath() + ".part");
            try {
                HttpURLConnection c = (HttpURLConnection) new URL(MODEL_URL).openConnection();
                c.setInstanceFollowRedirects(true);
                c.setConnectTimeout(15000);
                c.setReadTimeout(30000);
                long total = c.getContentLength();
                try (InputStream in = c.getInputStream(); FileOutputStream fos = new FileOutputStream(tmp)) {
                    byte[] buf = new byte[128 * 1024];
                    long done = 0, lastUi = 0;
                    int n;
                    while ((n = in.read(buf)) > 0) {
                        fos.write(buf, 0, n);
                        done += n;
                        long now = System.currentTimeMillis();
                        if (now - lastUi > 300) {
                            lastUi = now;
                            final int pct = total > 0 ? (int) (done * 100 / total) : 0;
                            final String txt = AndroidUtilities.formatFileSize(done) + (total > 0 ? " / " + AndroidUtilities.formatFileSize(total) : "");
                            AndroidUtilities.runOnUIThread(() -> {
                                progress.setProgress(pct);
                                progress.setMessage(txt);
                            });
                        }
                    }
                }
                c.disconnect();
                ok = tmp.length() > 1000000 && tmp.renameTo(modelFile());
            } catch (Throwable e) {
                FileLog.e(e);
            }
            final boolean fOk = ok;
            AndroidUtilities.runOnUIThread(() -> {
                try {
                    progress.dismiss();
                } catch (Throwable ignore) {
                }
                if (fOk) then.run();
                else toast("فشل التنزيل، تأكد من النت وجرب مرة ثانية");
            });
        }, "LiteGramWhisperDl").start();
    }

    /** Decodes any audio the phone can play (ogg/opus voice, mp4 round video...) to 16 kHz mono floats. */
    private static float[] decodeTo16kMono(File file) throws Exception {
        MediaExtractor ex = new MediaExtractor();
        ex.setDataSource(file.getAbsolutePath());
        int track = -1;
        MediaFormat format = null;
        for (int i = 0; i < ex.getTrackCount(); i++) {
            MediaFormat f = ex.getTrackFormat(i);
            String mime = f.getString(MediaFormat.KEY_MIME);
            if (mime != null && mime.startsWith("audio/")) {
                track = i;
                format = f;
                break;
            }
        }
        if (track < 0) {
            ex.release();
            return null;
        }
        ex.selectTrack(track);
        MediaCodec codec = MediaCodec.createDecoderByType(format.getString(MediaFormat.KEY_MIME));
        codec.configure(format, null, null, 0);
        codec.start();
        int sampleRate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE);
        int channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT);
        java.io.ByteArrayOutputStream pcmOut = new java.io.ByteArrayOutputStream();
        MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
        boolean inputDone = false, outputDone = false;
        long started = System.currentTimeMillis();
        while (!outputDone && System.currentTimeMillis() - started < 120000) {
            if (!inputDone) {
                int inIdx = codec.dequeueInputBuffer(10000);
                if (inIdx >= 0) {
                    ByteBuffer buf = codec.getInputBuffer(inIdx);
                    int size = ex.readSampleData(buf, 0);
                    if (size < 0) {
                        codec.queueInputBuffer(inIdx, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM);
                        inputDone = true;
                    } else {
                        codec.queueInputBuffer(inIdx, 0, size, ex.getSampleTime(), 0);
                        ex.advance();
                    }
                }
            }
            int outIdx = codec.dequeueOutputBuffer(info, 10000);
            if (outIdx >= 0) {
                ByteBuffer out = codec.getOutputBuffer(outIdx);
                if (out != null && info.size > 0) {
                    byte[] chunk = new byte[info.size];
                    out.position(info.offset);
                    out.get(chunk);
                    pcmOut.write(chunk);
                }
                codec.releaseOutputBuffer(outIdx, false);
                if ((info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) outputDone = true;
            } else if (outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                MediaFormat of = codec.getOutputFormat();
                sampleRate = of.getInteger(MediaFormat.KEY_SAMPLE_RATE);
                channels = of.getInteger(MediaFormat.KEY_CHANNEL_COUNT);
            }
        }
        codec.stop();
        codec.release();
        ex.release();

        byte[] raw = pcmOut.toByteArray();
        ShortBuffer sb = ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer();
        int frames = sb.remaining() / Math.max(1, channels);
        float[] mono = new float[frames];
        for (int i = 0; i < frames; i++) {
            float sum = 0;
            for (int ch = 0; ch < channels; ch++) sum += sb.get(i * channels + ch);
            mono[i] = sum / channels / 32768f;
        }
        if (sampleRate == 16000) return mono;
        int outLen = (int) ((long) frames * 16000 / sampleRate);
        float[] res = new float[outLen];
        double ratio = (double) sampleRate / 16000.0;
        for (int i = 0; i < outLen; i++) {
            double pos = i * ratio;
            int i0 = (int) pos;
            int i1 = Math.min(i0 + 1, frames - 1);
            double t = pos - i0;
            res[i] = (float) (mono[i0] * (1 - t) + mono[i1] * t);
        }
        return res;
    }

    private static void toast(String text) {
        AndroidUtilities.runOnUIThread(() -> {
            try {
                Toast.makeText(ApplicationLoader.applicationContext, text, Toast.LENGTH_SHORT).show();
            } catch (Throwable ignore) {
            }
        });
    }
}
