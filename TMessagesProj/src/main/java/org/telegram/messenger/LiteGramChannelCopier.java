package org.telegram.messenger;

import android.widget.Toast;

import org.telegram.tgnet.ConnectionsManager;
import org.telegram.tgnet.TLObject;
import org.telegram.tgnet.TLRPC;

import java.util.ArrayList;
import java.util.Collections;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * LiteGram "نسخ القناة": creates a private channel with the same name and photo,
 * forwards every post into it without the author line, and adds it to the
 * "المنسوخات" folder. Restricted (no-forwards) channels can't be copied: the
 * server refuses forwarding from them.
 */
public class LiteGramChannelCopier {

    public static final String FOLDER = "المنسوخات";
    private static volatile boolean busy;

    public static void copy(int account, long sourceDialogId) {
        if (busy) {
            toast("بعده ينسخ قناة ثانية، انتظر يخلص");
            return;
        }
        MessagesController mc = MessagesController.getInstance(account);
        TLRPC.Chat src = mc.getChat(-sourceDialogId);
        if (src == null) return;
        if (mc.isPeerNoForwardsRaw(sourceDialogId)) {
            toast("هاي القناة مقيدة، تيليجرام ما يسمح بنسخ منشوراتها");
            return;
        }
        busy = true;
        toast("بدا نسخ القناة… يطلعلك إشعار من يخلص");
        new Thread(() -> {
            try {
                run(account, src, sourceDialogId);
            } catch (Throwable e) {
                FileLog.e(e);
                toast("صار خطأ أثناء النسخ");
            } finally {
                busy = false;
            }
        }, "LiteGramCopy").start();
    }

    private static void run(int account, TLRPC.Chat src, long sourceDialogId) throws Exception {
        MessagesController mc = MessagesController.getInstance(account);

        // 1. create channel
        TLRPC.TL_channels_createChannel create = new TLRPC.TL_channels_createChannel();
        create.broadcast = true;
        create.title = src.title;
        TLRPC.ChatFull full = mc.getChatFull(src.id);
        create.about = full != null && full.about != null ? full.about : "";
        TLObject res = send(account, create);
        if (!(res instanceof TLRPC.Updates)) {
            toast("ما كدرت أسوي القناة");
            return;
        }
        TLRPC.Updates updates = (TLRPC.Updates) res;
        mc.processUpdates(updates, false);
        TLRPC.Chat dst = null;
        for (TLRPC.Chat c : updates.chats) {
            if (c.id != src.id) {
                dst = c;
                break;
            }
        }
        if (dst == null) {
            toast("ما كدرت أسوي القناة");
            return;
        }
        final TLRPC.Chat target = dst;
        AndroidUtilities.runOnUIThread(() -> mc.putChat(target, false));
        TLRPC.InputPeer toPeer = new TLRPC.TL_inputPeerChannel();
        toPeer.channel_id = dst.id;
        toPeer.access_hash = dst.access_hash;
        TLRPC.InputChannel toChannel = new TLRPC.TL_inputChannel();
        toChannel.channel_id = dst.id;
        toChannel.access_hash = dst.access_hash;

        // 2. same photo
        try {
            if (full != null && full.chat_photo instanceof TLRPC.TL_photo) {
                TLRPC.TL_inputPhoto ip = new TLRPC.TL_inputPhoto();
                ip.id = full.chat_photo.id;
                ip.access_hash = full.chat_photo.access_hash;
                ip.file_reference = full.chat_photo.file_reference;
                TLRPC.TL_inputChatPhoto icp = new TLRPC.TL_inputChatPhoto();
                icp.id = ip;
                TLRPC.TL_channels_editPhoto edit = new TLRPC.TL_channels_editPhoto();
                edit.channel = toChannel;
                edit.photo = icp;
                TLObject r = send(account, edit);
                if (r instanceof TLRPC.Updates) mc.processUpdates((TLRPC.Updates) r, false);
            }
        } catch (Throwable e) {
            FileLog.e(e);
        }

        // 3. folder
        addToFolder(account, dst.id);

        // 4. collect all post ids (newest -> oldest)
        TLRPC.InputPeer fromPeer = mc.getInputPeer(sourceDialogId);
        ArrayList<Integer> ids = new ArrayList<>();
        int offset = 0;
        while (true) {
            TLRPC.TL_messages_getHistory h = new TLRPC.TL_messages_getHistory();
            h.peer = fromPeer;
            h.offset_id = offset;
            h.limit = 100;
            TLObject r = send(account, h);
            if (!(r instanceof TLRPC.messages_Messages)) break;
            ArrayList<TLRPC.Message> msgs = ((TLRPC.messages_Messages) r).messages;
            if (msgs.isEmpty()) break;
            int min = Integer.MAX_VALUE;
            for (TLRPC.Message m : msgs) {
                if (!(m instanceof TLRPC.TL_messageService) && m.id > 0) ids.add(m.id);
                min = Math.min(min, m.id);
            }
            if (min == Integer.MAX_VALUE || min == offset) break;
            offset = min;
            Thread.sleep(300);
        }
        Collections.sort(ids);

        // 5. forward oldest -> newest, without author
        int done = 0;
        for (int i = 0; i < ids.size(); i += 100) {
            TLRPC.TL_messages_forwardMessages f = new TLRPC.TL_messages_forwardMessages();
            f.from_peer = fromPeer;
            f.to_peer = toPeer;
            f.drop_author = true;
            f.silent = true;
            for (int j = i; j < Math.min(ids.size(), i + 100); j++) {
                f.id.add(ids.get(j));
                f.random_id.add(Utilities.random.nextLong());
            }
            TLObject r = send(account, f);
            if (r instanceof TLRPC.Updates) {
                mc.processUpdates((TLRPC.Updates) r, false);
            }
            done += f.id.size();
            Thread.sleep(1500);
        }
        toast("✅ انتسخت القناة «" + src.title + "» (" + done + " منشور) وانحطت بمجلد " + FOLDER);
    }

    private static void addToFolder(int account, long channelId) {
        MessagesController mc = MessagesController.getInstance(account);
        MessagesController.DialogFilter existing = null;
        for (MessagesController.DialogFilter f : mc.dialogFilters) {
            if (FOLDER.equals(f.name)) {
                existing = f;
                break;
            }
        }
        TLRPC.TL_dialogFilter filter = new TLRPC.TL_dialogFilter();
        int id;
        if (existing != null) {
            id = existing.id;
            for (Long d : existing.alwaysShow) {
                TLRPC.InputPeer p = mc.getInputPeer(d);
                if (p != null) filter.include_peers.add(p);
            }
        } else {
            id = 2;
            while (mc.dialogFiltersById.get(id) != null) id++;
        }
        filter.id = id;
        filter.title = new TLRPC.TL_textWithEntities();
        filter.title.text = FOLDER;
        filter.title.entities = new ArrayList<>();
        filter.emoticon = "📁";
        filter.flags |= (1 << 25);
        TLRPC.InputPeer me = mc.getInputPeer(-channelId);
        if (me != null) filter.include_peers.add(me);
        TLRPC.TL_messages_updateDialogFilter req = new TLRPC.TL_messages_updateDialogFilter();
        req.id = id;
        req.filter = filter;
        req.flags |= 1;
        try {
            send(account, req);
        } catch (Throwable e) {
            FileLog.e(e);
        }
        AndroidUtilities.runOnUIThread(() -> mc.loadRemoteFilters(true));
    }

    /** Blocking request with FLOOD_WAIT handling. Runs on our own thread only. */
    private static TLObject send(int account, TLObject req) throws Exception {
        for (int attempt = 0; attempt < 5; attempt++) {
            final TLObject[] out = new TLObject[1];
            final TLRPC.TL_error[] err = new TLRPC.TL_error[1];
            CountDownLatch latch = new CountDownLatch(1);
            ConnectionsManager.getInstance(account).sendRequest(req, (response, error) -> {
                out[0] = response;
                err[0] = error;
                latch.countDown();
            });
            latch.await(60, TimeUnit.SECONDS);
            if (err[0] != null && err[0].text != null && err[0].text.startsWith("FLOOD_WAIT_")) {
                int sec = 5;
                try {
                    sec = Integer.parseInt(err[0].text.substring("FLOOD_WAIT_".length()));
                } catch (Exception ignore) {
                }
                toast("تيليجرام طالب انتظار " + sec + " ثانية، النسخ يكمل وحده");
                Thread.sleep((sec + 1) * 1000L);
                continue;
            }
            if (err[0] != null) {
                FileLog.e("LiteGram copy error " + err[0].text);
            }
            return out[0];
        }
        return null;
    }

    private static void toast(String text) {
        AndroidUtilities.runOnUIThread(() -> {
            try {
                Toast.makeText(ApplicationLoader.applicationContext, text, Toast.LENGTH_LONG).show();
            } catch (Throwable ignore) {
            }
        });
    }
}
