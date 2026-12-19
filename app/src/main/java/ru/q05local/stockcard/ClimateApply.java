package ru.q05local.stockcard;

import java.util.EnumMap;

/** One command per confirmed read. A new tap replaces the whole operation. */
final class ClimateApply {
    enum Step { POWER, AUTO, MANUAL, SPEED, DIRECTION, AC, TEMPERATURE, DRIVER, PASSENGER, LOOP, REAR, WAIT, DONE, FAILED }
    final ClimatePreset target;
    private final long started;
    private final EnumMap<Step,Integer> sent = new EnumMap<>(Step.class);
    private Step pending;
    private long issued;
    private boolean powered;
    private String lastDirection;
    private String error = "Нет данных";

    String error() { return error; }

    private static String failure(Step step) {
        switch (step) {
            case POWER: return "Питание";
            case AUTO: return "Сбой AUTO";
            case MANUAL: return "Остался AUTO";
            case SPEED: return "Сбой скорости";
            case DIRECTION: return "Сбой обдува";
            case AC: return "Сбой A/C";
            case TEMPERATURE: return "Сбой темп.";
            case DRIVER: return "Водитель";
            case PASSENGER: return "Пассажир";
            case LOOP: return "Рециркуляция";
            case REAR: return "Заднее стекло";
            default: return "Нет данных";
        }
    }

    ClimateApply(ClimatePreset target, long now) {
        this.target = target;
        started = now;
    }

    // FrontAirPresenter.switchAuto exits AUTO by reapplying the current fan speed.
    static void leaveAuto(Class<?> api, Object manager, int savedSpeed) throws ReflectiveOperationException {
        if (!(boolean)api.getMethod("isAuto").invoke(manager)) return;
        int fan=(int)api.getMethod("getFanSpeed").invoke(manager);
        api.getMethod("setFanSpeed", int.class).invoke(manager,fan>=1 && fan<=8 ? fan : savedSpeed);
    }

    Step next(boolean off, ClimatePreset actual, long now) {
        if (now - started >= (target.mask==0 ? 10500 : 18000)) return Step.FAILED;
        if (off && powered) { error="Выключено"; return Step.FAILED; } // Respect a subsequent manual shutdown.
        if (!off && actual == null) { error="Нет данных"; return Step.WAIT; }
        if (!off) powered = true;
        Step needed;
        if (off) needed = Step.POWER;
        else if (target.auto() != actual.auto()) needed = target.auto() ? Step.AUTO : Step.MANUAL;
        else if (target.speed != actual.speed) needed = Step.SPEED;
        else if (!target.direction.equals(actual.direction)) needed = Step.DIRECTION;
        else if (target.ac != actual.ac) needed = Step.AC;
        else if (!target.matches(actual)) needed = Step.TEMPERATURE;
        else if (target.driver!=ClimatePreset.NONE && target.driver!=actual.driver) needed=Step.DRIVER;
        else if (target.passenger!=ClimatePreset.NONE && target.passenger!=actual.passenger) needed=Step.PASSENGER;
        else if (target.loop!=ClimatePreset.NONE && target.loop!=actual.loop) needed=Step.LOOP;
        else if (target.rear!=ClimatePreset.NONE && target.rear!=actual.rear) needed=Step.REAR;
        else return Step.DONE;

        error=failure(needed);
        int missing=off?0:target.mask & ~actual.mask;
        if (needed==Step.DRIVER && (missing&1)!=0 || needed==Step.PASSENGER && (missing&2)!=0
                || needed==Step.LOOP && (missing&4)!=0 || needed==Step.REAR && (missing&8)!=0)
            return Step.WAIT;
        // Do not undo a new manual change to an already confirmed setting.
        if (pending!=null && (needed.ordinal()<pending.ordinal()
                || sent.containsKey(needed) && pending!=needed)) {
            error="Режим изменён";
            return Step.FAILED;
        }
        // Seven-mode panel buttons toggle a vent. Never repeat an unconfirmed tap.
        if (needed==Step.DIRECTION && actual.direction.equals(lastDirection))
            return now-issued<3200 ? Step.WAIT : Step.FAILED;
        if (needed==Step.REAR && pending==needed) return now-issued<3200 ? Step.WAIT : Step.FAILED;
        if (pending == needed && needed!=Step.DIRECTION && now - issued < 1000) return Step.WAIT;
        int count = sent.getOrDefault(needed, 0);
        if (count>=3) return now-issued<1600 ? Step.WAIT : Step.FAILED;
        if (needed!=Step.DIRECTION && count==2 && now-issued<1600) return Step.WAIT;
        if (needed==Step.DIRECTION) lastDirection=actual.direction;
        sent.put(needed, count + 1);
        pending = needed;
        issued = now;
        return needed;
    }
}
