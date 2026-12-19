package ru.q05local.stockcard;

final class LeavingLockState {
    private LeavingLockState() {}

    static Boolean decode(Object value) {
        if (value instanceof Boolean) return (Boolean) value;
        // Stock read conversion considers integer 2 enabled. Reject other sentinels.
        if (Integer.valueOf(2).equals(value)) return true;
        if (Integer.valueOf(1).equals(value)) return false;
        return null;
    }

    static boolean canToggle(Boolean confirmed, Boolean requested, Boolean stockChecked,
                             long ageMillis, long freshnessMillis) {
        return confirmed != null && requested == null && confirmed.equals(stockChecked)
                && ageMillis >= 0 && ageMillis < freshnessMillis;
    }
}
