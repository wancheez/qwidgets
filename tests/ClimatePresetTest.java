package ru.wancheez.b216widgets;

import static ru.wancheez.b216widgets.ClimateApply.Step.*;

public final class ClimatePresetTest {
    private static ClimatePreset manual(String direction, int speed) {
        return new ClimatePreset(22, direction, speed, true);
    }

    private static ClimatePreset comfort(int driver, int passenger, int loop, int rear) {
        return new ClimatePreset(22, "AUTO", 0, false, driver, passenger, loop, rear);
    }

    public static void main(String[] args) {
        ClimatePreset full = comfort(-3, 2, 1, 1);
        assert full.matches(ClimatePreset.decode(full.encode()));
        for (int mask = 0; mask <= 15; mask++) {
            ClimatePreset p = full.filter(mask);
            assert p.mask == mask && p.matches(ClimatePreset.decode(p.encode()));
        }
        for (String invalid : new String[]{null, "", full.encode() + ":1", "32.6:FACE:2:true:0:0:1:0",
                "21.2:FACE:2:true:0:0:1:0", "NaN:FACE:2:true:0:0:1:0", "21:FACE:9:true:0:0:1:0",
                "21:AUTO:3:false:0:0:1:0", "21:FACE:3:true:-4:0:1:0", "21:FACE_SV:3:true:0:0:1:0"})
            assert ClimatePreset.decode(invalid) == null;

        ClimatePreset goal = manual("FLOOR", 3);
        ClimatePreset face = manual("FACE", 3);
        ClimatePreset auto = full.filter(0);
        ClimateApply apply = new ClimateApply(goal, 0);
        assert apply.next(null, 0) == POWER;
        assert apply.next(null, 250) == WAIT;
        assert apply.next(auto, 500) == MANUAL;
        assert apply.next(manual("FACE", 2), 750) == SPEED;
        assert apply.next(face, 1000) == DIRECTION;
        assert apply.next(face, 2500) == WAIT;
        assert goal.nextVent(face.vents) == 2;
        assert apply.next(manual("FACE_FLOOR", 3), 2750) == DIRECTION;
        assert goal.nextVent(3) == 1;
        assert apply.next(goal, 3000) == DONE;

        apply = new ClimateApply(goal, 0);
        assert apply.next(face, 0) == DIRECTION;
        assert apply.next(goal, 250) == DONE; // Direct five-mode command.
        apply = new ClimateApply(goal, 0);
        assert apply.next(face, 0) == DIRECTION;
        assert apply.next(face, 3200) == FAILED;
        assert new ClimateApply(goal, 0).next(goal, 18000) == FAILED;
        apply = new ClimateApply(auto, 0);
        assert apply.next(face, 0) == AUTO;
        assert apply.next(null, 250) == FAILED; // Driver turned the system off.
        apply = new ClimateApply(goal, 0);
        assert apply.next(manual("FACE", 2), 0) == SPEED;
        assert apply.next(manual("FACE", 4), 250) == FAILED;
        apply = new ClimateApply(goal, 0);
        assert apply.next(new ClimatePreset(20, "FLOOR", 3, false), 0) == AC;
        assert apply.next(new ClimatePreset(20, "FLOOR", 3, true), 250) == TEMPERATURE;
        assert apply.next(manual("FLOOR", 4), 500) == FAILED;

        assert new ClimateApply(full, 0).next(auto, 0) == FAILED; // Missing requested fields.
        apply = new ClimateApply(full, 0);
        assert apply.next(comfort(2, 0, 0, 0), 0) == DRIVER;
        assert apply.next(comfort(2, 0, 0, 0), 250) == WAIT;
        assert apply.next(comfort(0, 0, 0, 0), 500) == DRIVER;
        assert apply.next(comfort(-3, 0, 0, 0), 750) == PASSENGER;
        assert apply.next(comfort(-3, 2, 0, 0), 1000) == LOOP;
        assert apply.next(comfort(-3, 2, 1, 0), 1250) == REAR;
        assert apply.next(comfort(-3, 2, 1, 0), 2500) == WAIT;
        assert apply.next(full, 2750) == DONE;
        System.out.println("Climate preset checks passed");
    }
}
