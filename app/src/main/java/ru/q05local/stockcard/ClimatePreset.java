package ru.q05local.stockcard;

final class ClimatePreset {
    final float temperature;
    final String direction;
    final int speed;
    final boolean ac;
    // Positive seat levels heat, negative levels ventilate. Zero explicitly switches off.
    static final int NONE=-99, DRIVER=1, PASSENGER=2, LOOP=4, REAR=8;
    final int driver, passenger, loop, rear;
    final int mask;

    ClimatePreset(float temperature, String direction, int speed, boolean ac) {
        this(temperature,direction,speed,ac,NONE,NONE,NONE,NONE);
    }

    ClimatePreset(float temperature,String direction,int speed,boolean ac,int driver,int passenger,int loop,int rear) {
        if (!valid(driver,-3,3) || !valid(passenger,-3,3) || !valid(loop,0,2) || !valid(rear,0,1))
            throw new IllegalArgumentException();
        this.driver=driver;
        this.passenger=passenger;
        this.loop=loop;
        this.rear=rear;
        mask=(driver==NONE?0:DRIVER)|(passenger==NONE?0:PASSENGER)|(loop==NONE?0:LOOP)|(rear==NONE?0:REAR);
        this.temperature = temperature;
        this.direction = direction;
        this.speed = auto() ? 0 : speed;
        this.ac = !auto() && ac;
        if (!(temperature >= 15 && temperature <= 33) || label() == null
                || (!auto() && (speed < 1 || speed > 10))) throw new IllegalArgumentException();
    }

    private static boolean valid(int n,int low,int high) { return n==NONE || n>=low && n<=high; }

    ClimatePreset filter(int keep) {
        return new ClimatePreset(temperature,direction,speed,ac,(keep&DRIVER)==0?NONE:driver,
                (keep&PASSENGER)==0?NONE:passenger,(keep&LOOP)==0?NONE:loop,(keep&REAR)==0?NONE:rear);
    }

    // Disabled options are dormant. Editing the fan must not erase them.
    ClimatePreset overwrite(ClimatePreset previous, int enabled) {
        if (mask != enabled) throw new IllegalArgumentException("Incomplete climate snapshot");
        if (previous == null) return this;
        return new ClimatePreset(temperature,direction,speed,ac,
                driver==NONE ? previous.driver : driver,
                passenger==NONE ? previous.passenger : passenger,
                loop==NONE ? previous.loop : loop,
                rear==NONE ? previous.rear : rear);
    }

    boolean comfortMatches(ClimatePreset other, int enabled) {
        int fields=mask & enabled;
        return other!=null && ((fields&DRIVER)==0 || driver==other.driver)
                && ((fields&PASSENGER)==0 || passenger==other.passenger)
                && ((fields&LOOP)==0 || loop==other.loop)
                && ((fields&REAR)==0 || rear==other.rear);
    }

    boolean matches(ClimatePreset other) {
        return other != null && Math.abs(temperature - other.temperature) < 0.05f
                && direction.equals(other.direction) && speed == other.speed && ac == other.ac;
    }

    boolean auto() { return "AUTO".equals(direction); }
    String label() {
        switch (direction) {
            case "AUTO": return "AUTO";
            case "FACE": case "FACE_SV": return "Лицо";
            case "FLOOR": case "FLOOR_SV": return "Ноги";
            case "DEFROST": case "DEFROST_SV": return "Стекло";
            case "FLOOR_DEFROST": return "Стекло и ноги";
            case "FACE_FLOOR": return "Лицо и ноги";
            case "FACE_DEFROST": return "Лицо и стекло";
            case "FACE_FLOOR_DEFROST": return "Все зоны";
            default: return null;
        }
    }

    // The seven-mode OEM panel has three individual vent buttons. Add the
    // requested outlets first so changing from face to feet never closes all.
    static String ventButton(String actual, String desired) {
        int from=vents(actual), to=vents(desired);
        int delta=to & ~from;
        if (delta==0) delta=from & ~to;
        switch (Integer.lowestOneBit(delta)) {
            case 1: return "FACE_SV";
            case 2: return "FLOOR_SV";
            case 4: return "DEFROST_SV";
            default: return null;
        }
    }

    private static int vents(String direction) {
        switch (direction) {
            case "FACE": return 1;
            case "FLOOR": return 2;
            case "FACE_FLOOR": return 3;
            case "DEFROST": return 4;
            case "FACE_DEFROST": return 5;
            case "FLOOR_DEFROST": return 6;
            case "FACE_FLOOR_DEFROST": return 7;
            default: throw new IllegalArgumentException();
        }
    }

    String encode() { return temperature + ":" + direction + ":" + speed + ":" + ac
            + (mask==0 ? "" : ":"+driver+":"+passenger+":"+loop+":"+rear); }
    static ClimatePreset decode(String value) {
        if (value == null) return null;
        try {
            String[] parts = value.split(":",-1);
            if ((parts.length != 4 && parts.length != 8) || !parts[3].matches("true|false")) return null;
            if (parts.length==8) return new ClimatePreset(Float.parseFloat(parts[0]),parts[1],
                    Integer.parseInt(parts[2]),Boolean.parseBoolean(parts[3]),Integer.parseInt(parts[4]),
                    Integer.parseInt(parts[5]),Integer.parseInt(parts[6]),Integer.parseInt(parts[7]));
            return new ClimatePreset(Float.parseFloat(parts[0]), parts[1],
                    Integer.parseInt(parts[2]), Boolean.parseBoolean(parts[3]));
        } catch (IllegalArgumentException bad) { return null; }
    }
}
