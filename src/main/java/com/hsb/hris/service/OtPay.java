package com.hsb.hris.service;

/** OT is paid by the minute: 2 h 02 min (2.03 h) at 281.25 an hour = 122 x 281.25 / 60 = 571.88. */
public final class OtPay {

    private OtPay() {}

    /** Whole minutes of an OT figure saved in hours (2.03 = 122 minutes). */
    public static long minutes(double hours) {
        return hours > 0 ? Math.round(hours * 60) : 0;
    }

    /** Pay for the OT minutes at the given rate per hour, rounded once to cents. */
    public static double amount(double hours, double ratePerHour) {
        if (hours <= 0 || ratePerHour <= 0) return 0.0;
        return Math.round(minutes(hours) * ratePerHour / 60.0 * 100.0) / 100.0;
    }
}
