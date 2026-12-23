package io.github.watchsync;

final class AlarmMapping {
    private static final int OFFSET = 1_500_000_000;
    private static final int LIMIT = 100_000_000;
    static final int XIAOMI_LEGAL_WORK_DAY = 128;
    static final int XIAOMI_LEGAL_OFF_DAY = 256;
    static final int XIAOMI_SHIFT_DAY = 512;

    static boolean isSupportedDays(int days) {
        return days >= 0 && (days <= 127
                || days == XIAOMI_LEGAL_WORK_DAY
                || days == XIAOMI_LEGAL_OFF_DAY
                || days == XIAOMI_SHIFT_DAY);
    }

    static int watchId(int id) {
        return id >= 0 && id < LIMIT ? OFFSET + id : -1;
    }

    static boolean owns(int id) {
        return id >= OFFSET && id < OFFSET + LIMIT;
    }

    static int phoneId(int id) {
        return owns(id) ? id - OFFSET : -1;
    }

    static int samsungRepeat(int days) {
        if (days == 0 || days == XIAOMI_LEGAL_WORK_DAY
                || days == XIAOMI_LEGAL_OFF_DAY || days == XIAOMI_SHIFT_DAY) return 1;
        int packed = 5;
        for (int day = 0; day < 7; day++) {
            if ((days & (1 << day)) != 0) {
                packed |= 1 << (day == 6 ? 28 : 24 - day * 4);
            }
        }
        return packed;
    }
}
