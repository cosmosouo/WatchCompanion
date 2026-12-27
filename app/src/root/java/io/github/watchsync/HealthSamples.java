package io.github.watchsync;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;

final class HealthSamples {
    static final String XIAOMI_SOURCE = "watchsync.galaxywatch";
    static final int STAGE_LIGHT = 3, STAGE_DEEP = 2, STAGE_REM = 4, STAGE_AWAKE = 5;
    static final int STAGE_UNSPECIFIED_ASLEEP = 0;

    enum Metric {
        STEPS, HEART_RATE, SLEEP, OXYGEN, CALORIES, EXERCISE;
        int bit() { return 1 << ordinal(); }
    }

    static final int WORKOUTS = Metric.CALORIES.bit() | Metric.EXERCISE.bit();

    record Point(long time, int offset, int value) { }
    record Stage(long start, long end, int type) { }
    record Sleep(int asleep, int light, int deep, int rem, int awake, int wakeCount, List<Stage> stages) { }
    record Row(Metric metric, long time, long end, int offset, double value, List<Stage> stages) { }

    private HealthSamples() { }

    static boolean samsungWatch(String manufacturer, String model) {
        return samsungWatch(manufacturer, model, false);
    }

    static boolean samsungWatch(String manufacturer, String model, boolean watchCategory) {
        String vendor = manufacturer == null ? "" : manufacturer.strip().toUpperCase(Locale.ROOT);
        boolean samsung = vendor.equals("SAMSUNG") || vendor.equals("SAMSUNG ELECTRONICS")
                || vendor.equals("SAMSUNG ELECTRONICS CO., LTD.") || vendor.equals("SAMSUNG ELECTRONICS CO., LTD");
        if (!vendor.isEmpty() && !samsung) return false;
        if (model == null || model.isBlank()) return watchCategory && samsung;
        String name = model.strip().toUpperCase(Locale.ROOT);
        return name.startsWith("GALAXY WATCH") || name.startsWith("SAMSUNG GALAXY WATCH")
                || name.matches("SM-(R[89][0-9]{2}|L[0-9]{3})[A-Z0-9]*(?:/[A-Z0-9]+)?");
    }

    static int samsungSleepStage(int value) {
        return switch (value) {
            case 40001 -> STAGE_AWAKE;
            case 40002 -> STAGE_LIGHT;
            case 40003 -> STAGE_DEEP;
            case 40004 -> STAGE_REM;
            default -> -1;
        };
    }

    private enum ExerciseType {
        WALKING(1001, 2), RUNNING(1002, 1), CLIMBING_STAIRS(1006, 301), TRACK_RUN(1007, 208),
        BASEBALL(2001, 603), SOFTBALL(2002, 604), BASKETBALL(4003, 19), SOCCER(4004, 600),
        HANDBALL(4005, 611), VOLLEYBALL(5001, 602), BEACH_VOLLEYBALL(5002, 617),
        TENNIS(6002, 609), BADMINTON(6003, 608), BALLET(8001, 402), BALLROOM_DANCE(8003, 411),
        PILATES(9001, 305), YOGA(9002, 12), ROPE_SKIPPING(10002, 14), CYCLING(11007, 6),
        HIKING(13001, 15), ROCK_CLIMBING(13002, 200), EXERCISE_BIKE(15003, 7),
        ROWING_MACHINE(15004, 13), ELLIPTICAL_TRAINER(15006, 11), STAIR_MACHINE(15007, 300);

        final int samsung;
        final int xiaomi;

        ExerciseType(int samsung, int xiaomi) {
            this.samsung = samsung;
            this.xiaomi = xiaomi;
        }
    }

    static int samsungExercise(int value) {
        for (ExerciseType type : ExerciseType.values()) if (type.samsung == value) return type.xiaomi;
        return 0;
    }

    static boolean validXiaomiExercise(double value) {
        for (ExerciseType type : ExerciseType.values()) if (type.xiaomi == value) return true;
        return false;
    }

    static Row workout(Metric metric, long start, long end, int offset, Number raw) {
        if (raw == null || start <= 0 || end <= start || end - start > 86_400 || !validOffset(offset)) return null;
        double value = raw.doubleValue();
        if (metric == Metric.EXERCISE && value == raw.intValue()) value = samsungExercise(raw.intValue());
        else if (metric != Metric.CALORIES) return null;
        if (!Double.isFinite(value) || value <= 0 || value > 20_000) return null;
        return new Row(metric, start, end, offset, value, List.of());
    }

    static final class StepIntervals {
        private final TreeMap<Long, StepMinute> minutes = new TreeMap<>();

        private record StepMinute(int offset, double[] rates) { }

        void add(long start, long end, int offset, long count) {
            long span = end - start;
            if (start < 0 || span <= 0 || span > 86_400 || count <= 0 || count > 1_000_000) return;
            double rate = (double) count / span;
            for (long minute = Math.floorDiv(start, 60) * 60; minute < end; minute += 60) {
                var bucket = minutes.computeIfAbsent(minute, ignored -> new StepMinute(offset, new double[60]));
                int from = (int) (Math.max(minute, start) - minute);
                int to = (int) (Math.min(minute + 60, end) - minute);
                for (int i = from; i < to; i++) bucket.rates()[i] = Math.max(bucket.rates()[i], rate);
            }
        }

        List<Point> points() {
            var result = new ArrayList<Point>();
            double remainder = 0;
            for (Map.Entry<Long, StepMinute> entry : minutes.entrySet()) {
                StepMinute bucket = entry.getValue();
                for (double rate : bucket.rates()) remainder += rate;
                int steps = (int) Math.floor(remainder + 0.5000001);
                remainder -= steps;
                if (steps > 0) result.add(new Point(entry.getKey(), bucket.offset(), Math.min(steps, 1_000_000)));
            }
            return result;
        }
    }

    static Sleep sleep(long start, long end, int offset, List<Stage> stages) {
        if (start <= 0 || end <= start || end - start > 86_400 || !validOffset(offset) || stages.size() > 256) return null;
        var ordered = new ArrayList<>(new LinkedHashSet<>(stages));
        ordered.sort(Comparator.comparingLong(Stage::start));
        var timeline = new ArrayList<Stage>();
        int asleep = 0, light = 0, deep = 0, rem = 0, awake = 0, wakeCount = 0;
        long previous = start;
        int last = -1;
        for (Stage stage : ordered) {
            if (!validStage(stage.type)) return null;
            long from = Math.max(stage.start, start);
            long until = Math.min(stage.end, end);
            if (until <= from) continue;
            if (from < previous) return null;
            int time = (int) (until - from);
            switch (stage.type) {
                case STAGE_UNSPECIFIED_ASLEEP -> asleep += time;
                case STAGE_LIGHT -> { light += time; asleep += time; }
                case STAGE_DEEP -> { deep += time; asleep += time; }
                case STAGE_REM -> { rem += time; asleep += time; }
                case STAGE_AWAKE -> {
                    awake += time;
                    if (last != STAGE_AWAKE || from != previous) wakeCount++;
                }
                default -> { }
            }
            if (stage.type >= STAGE_DEEP && stage.type <= STAGE_AWAKE) timeline.add(new Stage(from, until, stage.type));
            previous = until;
            last = stage.type;
        }
        return asleep == 0 ? null : new Sleep(asleep, light, deep, rem, awake, wakeCount, List.copyOf(timeline));
    }

    static boolean validStage(long type) {
        return type == STAGE_UNSPECIFIED_ASLEEP || type >= STAGE_DEEP && type <= STAGE_AWAKE;
    }

    static boolean validOffset(int seconds) { return Math.abs((long) seconds) <= 64800; }
}
