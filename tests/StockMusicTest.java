package ru.wancheez.b216widgets;

import java.util.List;
import java.util.Map;
import java.util.Set;
import static ru.wancheez.b216widgets.SourceChoice.Step.*;

public final class StockMusicTest {
    public static void main(String[] args) {
        String spotify = MediaPackages.SPOTIFY, yandex = MediaPackages.YANDEX_MUSIC;
        String sp = spotify + "=25", ya = yandex + "=25";
        String bt = "local=1", usb = "local=2", qq = "qq=3";
        Set<String> nativeKeys = Set.of(bt, usb, qq);
        Map<String, String> apps = Map.of(spotify, sp, yandex, ya);
        List<String> installed = List.of(spotify, yandex);
        for (int mode : new int[]{MusicOptions.OFF, MusicOptions.RESUME, MusicOptions.ALWAYS}) {
            MusicOptions last = new MusicOptions("", mode, 10);
            MusicOptions fixed = new MusicOptions(spotify, mode, 10);
            for (String saved : List.of(bt, usb, qq, sp, ya)) {
                assert saved.equals(SourceChoice.restore(last, installed, saved, bt, nativeKeys, apps));
                assert saved.equals(SourceChoice.restore(last, installed, null, saved, nativeKeys, apps));
                assert sp.equals(SourceChoice.restore(fixed, installed, saved, bt, nativeKeys, apps));
            }
            assert bt.equals(SourceChoice.restore(last, List.of(yandex), sp, bt, nativeKeys, apps));
            assert SourceChoice.restore(last, installed, "unknown", "local=9", nativeKeys, apps) == null;
        }
        Autoplay cycle = new Autoplay();
        MusicOptions delayed = new MusicOptions("", MusicOptions.ALWAYS, 60);
        cycle.boot(7, 6, true, false, 1000);
        assert cycle.restoring(delayed, 50000);
        assert cycle.remaining(delayed, 50000) == 11000;
        cycle.consumePlay();
        assert cycle.remaining(delayed, 62000) == -1;
        assert cycle.restoring(delayed, 62000);
        assert !cycle.restoring(delayed, 77000);
        cycle.sleep();
        assert cycle.wake(false, 80000);
        assert cycle.restoring(MusicOptions.DEFAULT, 81000);
        assert cycle.remaining(MusicOptions.DEFAULT, 81000) == -1;
        cycle.cancel();
        assert !cycle.restoring(delayed, 82000);

        SourceChoice choice = new SourceChoice();
        // A source tap never takes the fullscreen or second Play paths.
        int id = choice.begin(spotify, true, 1000);
        assert choice.switchingTo(spotify) && !choice.switchingTo(yandex);
        assert !choice.confirmed(yandex, 1200);
        assert choice.pending(id);
        assert choice.remaining(2800) == 4200;
        assert choice.retry(id, true, false, false, false) == STOP;
        assert choice.retry(id, false, false, true, false) == STOP;
        assert choice.confirmed(spotify, 6999);
        assert !choice.pending(id);
        assert !choice.confirmed(spotify, 6999);

        id = choice.begin(spotify, true, 10000);
        assert choice.expired(16000);
        assert choice.remaining(16500) == 0;
        assert !choice.confirmed(spotify, 16000);
        assert !choice.pending(id);
        id = choice.begin(spotify, true, 20000);
        choice.cancel();
        assert !choice.pending(id);
        assert !choice.confirmed(spotify, 21000);
        id = choice.begin(spotify, true, 23000);
        choice.begin(yandex, true, 24000);
        assert !choice.pending(id);
        assert !choice.confirmed(spotify, 24500);
        assert choice.confirmed(yandex, 25000);

        // A direct press of Play retains its existing launch policy.
        id = choice.begin(spotify, false, 30000);
        assert choice.retry(id, true, false, true, false) == OPEN;
        assert choice.retry(id, false, false, false, false) == WAIT;
        assert choice.retry(id, false, false, true, false) == PLAY;
        assert choice.retry(id, false, false, true, false) == WAIT;
        assert !choice.confirmed(spotify, 31000);
        assert !choice.pending(id);
        id = choice.begin(spotify, false, 32000);
        assert choice.retry(id, true, true, true, false) == WAIT;
        assert choice.retry(id, true, true, true, true) == STOP;

        CoverTransition cover = new CoverTransition();
        assert !cover.begin(spotify);
        assert cover.finish(cover.revision(), true);
        assert cover.begin(spotify);
        int empty = cover.revision();
        assert cover.begin(spotify);
        int next = cover.revision();
        assert !cover.finish(empty, true);
        assert !cover.finish(empty, false);
        assert cover.finish(next, true);
        assert !cover.finish(next, false);
        assert cover.begin(spotify);
        assert cover.finish(cover.revision(), false);
        assert !cover.begin(spotify);
        assert cover.finish(cover.revision(), true);
        assert !cover.begin(yandex);
        System.out.println("Source restore, fallback, cancellation and cover changes passed");
    }
}
