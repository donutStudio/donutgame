package com.donutsforlife11.zombiesurvival;

public final class SurvivalBalanceChecks {
    public static void main(String[] args) {
        for (double difficulty : new double[] { 0, .5, 1 }) {
            double previous = 0;
            for (int day = 1; day <= 10000; day++) {
                double pressure = SurvivalBalance.budget(day, 1, difficulty, .2, .14, .75);
                check(Double.isFinite(pressure) && pressure >= previous, "Endless pressure must stay finite and monotonic");
                check(SurvivalBalance.budget(day, 4, difficulty, .2, .14, .75) > pressure, "Co-op needs additional pressure");
                previous = pressure;
            }
        }
        check(SurvivalBalance.age(1, 1) == 1, "Brutal difficulty must still start with day-one enemies");
        check(SurvivalBalance.budget(8, 1, 0, .2, .14, .75) < SurvivalBalance.budget(8, 1, 1, .2, .14, .75), "Overall difficulty must affect pressure");
        check(SurvivalBalance.breakSeconds(50, 5.5, 2, 60) <= 60, "Obsidian must remain breakable in a bounded time");
        check(SurvivalBalance.breakSeconds(0, 5.5, 2, 60) >= 2, "Zero-hardness blocks must not break instantly");
        check(SurvivalBalance.groupSpeed(8, .65) < 8, "A crowd must have diminishing returns");
        check(SurvivalBalance.groupSpeed(4, .65) > SurvivalBalance.groupSpeed(1, .65), "Appropriate equipment must accelerate digging");
        check(Double.isFinite(SurvivalBalance.budget(Integer.MAX_VALUE, 16, 1, .2, .14, .75)), "Unbounded days must not overflow");
        System.out.println("Survival balance checks passed (30,000 day/player scenarios).");
    }

    private static void check(boolean value, String message) {
        if (!value) {
            throw new AssertionError(message);
        }
    }
}
