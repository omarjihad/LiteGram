package org.telegram.ui;

import android.content.Context;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;

import org.telegram.messenger.LiteGramConfig;
import org.telegram.messenger.MessagesController;
import org.telegram.messenger.R;
import org.telegram.messenger.UserConfig;
import org.telegram.ui.ActionBar.ActionBar;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Cells.HeaderCell;
import org.telegram.ui.Cells.TextCheckCell;
import org.telegram.ui.Cells.TextInfoPrivacyCell;
import org.telegram.ui.Components.LayoutHelper;

/** LiteGram: "إعدادات LiteGram" screen with all LiteGram switches. */
public class LiteGramSettingsActivity extends BaseFragment {

    private LinearLayout list;
    private TextCheckCell ghostRead, ghostTyping, ghostOnline, ghostStory, ghostVoice;

    @Override
    protected boolean useSimpleActionBar() {
        return true;
    }

    @Override
    public View createView(Context context) {
        simpleActionBar.setBackButtonImage(R.drawable.ic_ab_back);
        simpleActionBar.setTitle("إعدادات LiteGram");
        simpleActionBar.setActionBarMenuOnItemClick(new ActionBar.ActionBarMenuOnItemClick() {
            @Override
            public void onItemClick(int id) {
                if (id == -1) {
                    finishFragment();
                }
            }
        });

        FrameLayout root = new FrameLayout(context);
        root.setBackgroundColor(Theme.getColor(Theme.key_windowBackgroundGray));
        ScrollView scroll = new ScrollView(context);
        root.addView(scroll, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.MATCH_PARENT));
        list = new LinearLayout(context);
        list.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(list, new ScrollView.LayoutParams(ScrollView.LayoutParams.MATCH_PARENT, ScrollView.LayoutParams.WRAP_CONTENT));

        header(context, "🔔 الإشعارات");
        TextCheckCell notif = new TextCheckCell(context);
        notif.setBackground(Theme.getSelectorDrawable(true));
        notif.setTextAndValueAndCheck("تفعيل الإشعارات", "الخاص كله مفتوح، والكروبات والقنوات مقفولة لحد ما تفتحها بنفسك", LiteGramConfig.notificationsEnabled(), true, false);
        notif.setOnClickListener(v -> {
            boolean value = !LiteGramConfig.notificationsEnabled();
            if (value) {
                boolean first = !LiteGramConfig.get("notif_setup_done", false);
                org.telegram.messenger.LiteGramTools.enableNotifications(getParentActivity(), first);
                LiteGramConfig.set("notif_setup_done", true);
            } else {
                org.telegram.messenger.LiteGramTools.disableNotifications();
            }
            notif.setChecked(value);
        });
        list.addView(notif, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
        info(context, "تفتح إشعارات قناة أو كروب من داخلها: اضغط على اسمها فوق ← الإشعارات. يطلع إشعار صغير ثابت «متصل» حتى يبقى التطبيق يستلم الرسائل بالخلفية.");

        header(context, "🌐 البروكسي الذكي");
        TextCheckCell proxy = new TextCheckCell(context);
        proxy.setBackground(Theme.getSelectorDrawable(true));
        proxy.setTextAndValueAndCheck("تفعيل البروكسي الذكي", "يختار أسرع بروكسي لشبكتك ويبدله لحاله إذا علك", org.telegram.messenger.LiteGramProxy.enabled(), true, false);
        proxy.setOnClickListener(v -> {
            boolean value = !org.telegram.messenger.LiteGramProxy.enabled();
            if (value) org.telegram.messenger.LiteGramProxy.enable(null);
            else org.telegram.messenger.LiteGramProxy.disable();
            proxy.setChecked(value);
        });
        list.addView(proxy, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
        info(context, "اختياري: شغله إذا تيليجرام بطيء أو محجوب عندك. يفحص مئات البروكسيات من جهازك ويختار الأسرع.");

        header(context, "🔤 الخط");
        TextCheckCell font = new TextCheckCell(context);
        font.setBackground(Theme.getSelectorDrawable(true));
        font.setTextAndValueAndCheck("خط التطبيق", fontName(org.telegram.messenger.LiteGramFonts.current()), false, true, false);
        font.getCheckBox().setVisibility(View.GONE);
        font.setOnClickListener(v -> showFonts());
        list.addView(font, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

        header(context, "👻 الوضع الشبح");
        TextCheckCell ghost = toggle(context, "تفعيل الوضع الشبح", "زر التشغيل الرئيسي", "ghost", false, true);
        ghostRead = toggle(context, "إخفاء القراءة", "ما يبين إنك شفت الرسالة لحد ما ترد", "ghost_read", true, true);
        ghostTyping = toggle(context, "إخفاء «يكتب الآن»", null, "ghost_typing", true, true);
        ghostOnline = toggle(context, "إخفاء متصل الآن", "تبين غير متصل حتى وانت فاتح التطبيق", "ghost_online", false, true);
        ghostStory = toggle(context, "إخفاء مشاهدة الستوري", "تشوف الستوري وما يطلع اسمك بالمشاهدين", "ghost_story", true, true);
        ghostVoice = toggle(context, "إخفاء الاستماع للبصمات", "ما يطلع للمرسل إنك سمعت البصمة", "ghost_voice", true, false);
        info(context, "بالخاص والكروبات: ما يطلع للطرف الثاني إنك قريت رسائله. أول ما ترسل رسالة بالمحادثة تنحسب مقروءة طبيعي.");
        ghost.setOnClickListener(v -> {
            boolean value = !LiteGramConfig.ghostMode();
            LiteGramConfig.set("ghost", value);
            ghost.setChecked(value);
            updateGhostChildren();
            if (!value) {
                for (int a = 0; a < UserConfig.MAX_ACCOUNT_COUNT; a++) {
                    if (UserConfig.getInstance(a).isClientActivated()) {
                        MessagesController.getInstance(a).liteFlushAllGhostReads();
                    }
                }
            }
        });
        updateGhostChildren();

        header(context, "💬 الرسائل");
        toggle(context, "حفظ الرسائل المحذوفة", "تضل عندك وعليها 🗑️ حتى لو ما شفتها", "keep_deleted", true, true);
        toggle(context, "الحفظ من القنوات المقيدة", "نسخ وحفظ وتصوير الشاشة بالقنوات اللي تمنعها", "save_restricted", true, true);
        toggle(context, "ترجمة مجانية", "ترجمة الرسائل والمحادثات بدون Premium", "free_translate", true, true);
        toggle(context, "الترجمة من كل اللغات", "زر الترجمة يطلع لأي لغة، حتى العربي", "translate_all", true, true);
        toggle(context, "سجل التعديلات", "تحفظ النص القبلي إذا أحد عدّل رسالته", "edit_history", true, true);
        toggle(context, "حفظ الصور والفيديوهات الذاتية", "تنحفظ بالمعرض والمحفوظات أول ما تفتحها", "save_view_once", true, true);
        toggle(context, "تحميل الستوري", "زر حفظ بالمعرض بقائمة أي ستوري", "story_download", true, true);
        toggle(context, "تنقية صوت البصمات", "يشيل الضوضاء ويوضح صوتك وانت تسجل", "voice_enhance", true, true);
        toggle(context, "تثبيت بلا حدود", "تثبت محادثات أكثر من 5 (الزايدة تنحفظ على جهازك)", "unlimited_pins", true, false);
        info(context, "التحويل من القنوات المقيدة يبقى ممنوع من سيرفرات تيليجرام نفسها، بس الحفظ والنسخ يشتغلن.");

        header(context, "⚡ أخرى");
        toggle(context, "عرض الـ ID", "يطلع ID الحساب أو الكروب أو القناة بصفحة المعلومات", "show_ids", true, true);
        toggle(context, "التحميل والرفع السريع", "قطع أكبر واتصالات أكثر، وتطلع السرعة بالثانية", "fast_download", true, true);
        toggle(context, "إخفاء المزعجات", "إعلانات القنوات والبوتات، تنبيهات الهدايا وأعياد الميلاد، القنوات المقترحة، أزرار Premium", "hide_annoyances", true, true);
        toggle(context, "حسابات أكثر", "لحد 10 حسابات بدل 3", "more_accounts", true, false);

        header(context, "🔄 التحديثات");
        toggle(context, "التحقق التلقائي من التحديثات", "يطلعلك تنبيه أول ما تنزل نسخة جديدة", "auto_update", true, true);
        TextCheckCell check = new TextCheckCell(context);
        check.setBackground(Theme.getSelectorDrawable(true));
        check.setTextAndValueAndCheck("التحقق من التحديثات هسه", "النسخة الحالية: " + org.telegram.messenger.BuildVars.LITEGRAM_BUILD, false, true, false);
        check.getCheckBox().setVisibility(View.GONE);
        check.setOnClickListener(v -> org.telegram.messenger.LiteGramTools.checkForUpdate(getParentActivity(), true));
        list.addView(check, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

        header(context, "🐢 تقرير التعليق");
        TextCheckCell freeze = new TextCheckCell(context);
        freeze.setBackground(Theme.getSelectorDrawable(true));
        int freezes = org.telegram.messenger.LiteGramFreeze.count();
        freeze.setTextAndValueAndCheck("نسخ تقرير التعليق", freezes == 0 ? "ماكو تعليق مسجل من فتحت التطبيق" : "تسجل " + freezes + " تعليق، انسخه ودزه حتى ينصلح", false, true, false);
        freeze.getCheckBox().setVisibility(View.GONE);
        freeze.setOnClickListener(v -> {
            String report = org.telegram.messenger.LiteGramFreeze.report();
            org.telegram.messenger.AndroidUtilities.addToClipboard(report);
            android.widget.Toast.makeText(context, "تم نسخ التقرير، دزه بالمحادثة", android.widget.Toast.LENGTH_SHORT).show();
        });
        list.addView(freeze, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
        info(context, "التطبيق يسجل لحاله وين يعلك (أكثر من نص ثانية). انسخ التقرير ودزه حتى نعرف السبب بالضبط.");
        TextCheckCell heap = new TextCheckCell(context);
        heap.setBackground(Theme.getSelectorDrawable(true));
        heap.setTextAndValueAndCheck("تحليل الذاكرة", "يفحص شنو مالي ذاكرة التطبيق ويضيفه للتقرير (يوكف التطبيق دقيقة تقريباً)", false, true, false);
        heap.getCheckBox().setVisibility(View.GONE);
        heap.setOnClickListener(v -> {
            if (org.telegram.messenger.LiteGramHeap.isBusy()) {
                android.widget.Toast.makeText(context, "بعده يحلل، انتظر", android.widget.Toast.LENGTH_SHORT).show();
                return;
            }
            android.widget.Toast.makeText(context, "بدأ التحليل، لا تطلع من التطبيق لحد ما يخلص", android.widget.Toast.LENGTH_LONG).show();
            org.telegram.messenger.LiteGramHeap.run(text -> {
                String report = org.telegram.messenger.LiteGramFreeze.report();
                org.telegram.messenger.AndroidUtilities.addToClipboard(report);
                android.widget.Toast.makeText(context, "خلص التحليل وانتسخ التقرير، دزه بالمحادثة", android.widget.Toast.LENGTH_LONG).show();
            });
        });
        list.addView(heap, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
        info(context, "LiteGram — مبني على Telegram for Android");

        fragmentView = root;
        return fragmentView;
    }

    private static String fontName(String key) {
        for (String[] f : org.telegram.messenger.LiteGramFonts.FONTS) {
            if (f[0].equals(key)) return f[1];
        }
        return org.telegram.messenger.LiteGramFonts.FONTS[0][1];
    }

    private void showFonts() {
        if (getParentActivity() == null) return;
        String[][] fonts = org.telegram.messenger.LiteGramFonts.FONTS;
        CharSequence[] items = new CharSequence[fonts.length];
        String current = org.telegram.messenger.LiteGramFonts.current();
        for (int i = 0; i < fonts.length; i++) {
            android.text.SpannableString sp = new android.text.SpannableString((fonts[i][0].equals(current) ? "✓ " : "") + fonts[i][1] + " — أهلاً بيك ب LiteGram 123");
            android.graphics.Typeface tf = org.telegram.messenger.LiteGramFonts.regular(fonts[i][0]);
            if (tf != null) {
                sp.setSpan(new org.telegram.ui.Components.TypefaceSpan(tf), 0, sp.length(), android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            }
            items[i] = sp;
        }
        new org.telegram.ui.ActionBar.AlertDialog.Builder(getParentActivity())
                .setTitle("اختار الخط")
                .setItems(items, (d, which) -> {
                    String key = fonts[which][0];
                    if (key.equals(current)) return;
                    new org.telegram.ui.ActionBar.AlertDialog.Builder(getParentActivity())
                            .setTitle("تغيير الخط")
                            .setMessage("التطبيق راح يعيد تشغيل نفسه حتى يتطبق الخط على كل الشاشات.")
                            .setPositiveButton("طبّق", (d2, w2) -> org.telegram.messenger.LiteGramFonts.choose(getParentActivity(), key))
                            .setNegativeButton("إلغاء", null)
                            .show();
                })
                .show();
    }

    private void updateGhostChildren() {
        boolean on = LiteGramConfig.ghostMode();
        for (TextCheckCell c : new TextCheckCell[]{ghostRead, ghostTyping, ghostOnline, ghostStory, ghostVoice}) {
            if (c != null) {
                c.setEnabled(on, null);
                c.setAlpha(on ? 1f : 0.5f);
            }
        }
    }

    private void header(Context context, String text) {
        HeaderCell h = new HeaderCell(context);
        h.setText(text);
        h.setBackgroundColor(Theme.getColor(Theme.key_windowBackgroundWhite));
        list.addView(h, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
    }

    private void info(Context context, String text) {
        TextInfoPrivacyCell c = new TextInfoPrivacyCell(context);
        c.setText(text);
        list.addView(c, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
    }

    private TextCheckCell toggle(Context context, String title, String subtitle, String key, boolean def, boolean divider) {
        TextCheckCell cell = new TextCheckCell(context);
        cell.setBackground(Theme.getSelectorDrawable(true));
        if (subtitle != null) {
            cell.setTextAndValueAndCheck(title, subtitle, LiteGramConfig.get(key, def), true, divider);
        } else {
            cell.setTextAndCheck(title, LiteGramConfig.get(key, def), divider);
        }
        cell.setOnClickListener(v -> {
            if (!cell.isEnabled()) return;
            boolean value = !LiteGramConfig.get(key, def);
            LiteGramConfig.set(key, value);
            cell.setChecked(value);
        });
        list.addView(cell, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
        return cell;
    }
}
