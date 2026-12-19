package ru.q05local.keyprobe;

/** Follow new lines only. EOF on the controlling pipe stops the child even on app exit. */
final class RollerStream {
    static final String FILE = "/ziplog/incalllog/vehiclelog/log";
    static final String COMMAND =
            "f=" + FILE + "; echo Q05_ACCESS; [ -f \"$f\" ] && [ -r \"$f\" ] || exit 1; "
            + "set -- $(stat -c '%i %s' \"$f\"); [ $# = 2 ] || exit 1; ino=$1; n=$2; "
            + "tail -c +$((n+1)) -f \"$f\" </dev/null & child=$!; echo Q05_READY; "
            + "trap 'kill $child 2>/dev/null; wait $child 2>/dev/null' EXIT; "
            + "while read -r tick; do kill -0 $child 2>/dev/null || exit 1; "
            + "set -- $(stat -c '%i %s' \"$f\"); "
            + "if [ $# != 2 ] || [ \"$ino\" != \"$1\" ] || [ \"$2\" -lt \"$n\" ]; "
            + "then echo Q05_ROTATED; exit 1; fi; n=$2; done";
}
