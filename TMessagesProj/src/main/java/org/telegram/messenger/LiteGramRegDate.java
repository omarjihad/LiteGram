package org.telegram.messenger;

import java.util.Calendar;

/**
 * LiteGram: approximate account creation date from the user ID.
 * Telegram hands out user IDs in increasing order, so the date is interpolated between known
 * (ID, date) points. It is an estimate (usually right to within a few weeks), not an exact date.
 */
public class LiteGramRegDate {

    // {user id, unix time of registration}, sorted by id.
    private static final long[][] POINTS = {
            {1000000L, 1380326400L},    // 2013-09
            {2768409L, 1383264000L},    // 2013-11
            {7679610L, 1388448000L},    // 2013-12
            {11538514L, 1391212000L},   // 2014-02
            {15835244L, 1392940000L},
            {23646077L, 1393459000L},
            {38015510L, 1393632000L},   // 2014-03
            {44634663L, 1399334000L},   // 2014-05
            {46145305L, 1400198000L},
            {54845238L, 1411257000L},   // 2014-09
            {63263518L, 1414454000L},   // 2014-10
            {101260938L, 1425600000L},  // 2015-03
            {111220210L, 1429574000L},  // 2015-04
            {122600695L, 1437782000L},  // 2015-07
            {130029930L, 1441324000L},  // 2015-09
            {133909606L, 1444176000L},  // 2015-10
            {157242073L, 1446768000L},  // 2015-11
            {171295414L, 1457481000L},  // 2016-03
            {181783990L, 1460246000L},  // 2016-04
            {222021233L, 1465344000L},  // 2016-06
            {225034354L, 1466208000L},
            {278941742L, 1473465000L},  // 2016-09
            {285253072L, 1476835000L},  // 2016-10
            {294851037L, 1479600000L},  // 2016-11
            {297621225L, 1481846000L},  // 2016-12
            {328594461L, 1482969000L},
            {337808429L, 1487707000L},  // 2017-02
            {369669043L, 1490918000L},  // 2017-03
            {400169472L, 1501459000L},  // 2017-07
            {805158066L, 1563208000L},  // 2019-07
            {1974255900L, 1634000000L}, // 2021-10
            {5000000000L, 1640995200L}, // 2022-01 (ids jumped past 2^31 to 5e9)
            {5500000000L, 1656633600L}, // 2022-07
            {6000000000L, 1672531200L}, // 2023-01
            {6500000000L, 1690848000L}, // 2023-08
            {7000000000L, 1711929600L}, // 2024-04
            {7500000000L, 1727740800L}, // 2024-10
            {8000000000L, 1743465600L}, // 2025-04
            {8500000000L, 1759276800L}, // 2025-10
    };

    private static final String[] MONTHS = {
            "كانون الثاني", "شباط", "آذار", "نيسان", "أيار", "حزيران",
            "تموز", "آب", "أيلول", "تشرين الأول", "تشرين الثاني", "كانون الأول"
    };

    /** @return unix time (seconds), or 0 when the id can't be dated. */
    public static long estimate(long userId) {
        if (userId <= 0) return 0;
        long[] first = POINTS[0];
        if (userId <= first[0]) return first[1];
        for (int i = 1; i < POINTS.length; i++) {
            long[] a = POINTS[i - 1];
            long[] b = POINTS[i];
            if (userId <= b[0]) {
                double f = (double) (userId - a[0]) / (double) (b[0] - a[0]);
                return a[1] + Math.round(f * (b[1] - a[1]));
            }
        }
        // Newer than the last point: continue the latest pace, never past today.
        long[] a = POINTS[POINTS.length - 2];
        long[] b = POINTS[POINTS.length - 1];
        double perId = (double) (b[1] - a[1]) / (double) (b[0] - a[0]);
        long t = b[1] + Math.round((userId - b[0]) * perId);
        return Math.min(t, System.currentTimeMillis() / 1000L);
    }

    /** e.g. "تقريباً آذار 2019  •  عمره 7 سنوات" */
    public static String format(long userId) {
        long t = estimate(userId);
        if (t <= 0) return null;
        Calendar c = Calendar.getInstance();
        c.setTimeInMillis(t * 1000L);
        String date = "تقريباً " + MONTHS[c.get(Calendar.MONTH)] + " " + c.get(Calendar.YEAR);
        long months = (System.currentTimeMillis() / 1000L - t) / (30L * 24 * 3600);
        String age;
        if (months < 1) {
            age = "جديد";
        } else if (months < 12) {
            age = "عمره " + months + (months <= 10 && months >= 3 ? " أشهر" : " شهر");
        } else {
            long years = months / 12;
            age = "عمره " + (years == 1 ? "سنة" : years == 2 ? "سنتين" : years + (years <= 10 ? " سنوات" : " سنة"));
        }
        return date + "  •  " + age;
    }
}
