package ru.wancheez.b216widgets;

import java.util.List;

public final class AutoplayTest {
    public static void main(String[] args) {
        MusicOptions resume = new MusicOptions("", MusicOptions.RESUME, 180);
        MusicOptions always = new MusicOptions(MediaPackages.SPOTIFY, MusicOptions.ALWAYS, 0);
        assert !MusicOptions.DEFAULT.enabled(true);
        assert MusicOptions.DEFAULT.seconds == 10;
        assert !new MusicOptions("", 3, 5).enabled(true);
        assert new MusicOptions("", 1, 200).seconds == 180;
        assert new MusicOptions("", 1, -1).seconds == 0;
        assert always.choose(MediaPackages.LITE, MediaPackages.PLAYERS).equals(MediaPackages.SPOTIFY);
        assert always.choose(MediaPackages.LITE, List.of(MediaPackages.LITE)).equals(MediaPackages.LITE);
        assert resume.choose(MediaPackages.YANDEX_RADIO, MediaPackages.PLAYERS).equals(MediaPackages.YANDEX_RADIO);
        assert always.choose(null, List.of()) == null;

        Autoplay cycle = new Autoplay();
        cycle.boot(10, 9, true, true, 1000);
        assert cycle.playingAtStartup(resume, 1000);
        assert !cycle.playingAtStartup(resume, 196001);
        assert cycle.remaining(resume, 1000) == 180000;
        assert cycle.remaining(resume, 180999) == 1;
        assert cycle.remaining(resume, 181000) == 0;
        assert cycle.remaining(MusicOptions.DEFAULT, 1010) == -1;
        assert !cycle.wake(true, 1010);
        cycle.cancel();
        assert cycle.remaining(always, 1010) == -1;
        cycle = new Autoplay();
        cycle.boot(10, 10, true, true, 2000);
        assert cycle.remaining(always, 2000) == -1;
        cycle.sleep();
        assert cycle.wake(false, 3000);
        assert cycle.remaining(resume, 3000) == -1;
        assert cycle.remaining(always, 3000) == 0;
        cycle.sleep();
        assert cycle.remaining(always, 4000) == -1;
        assert cycle.wake(true, 5000);
        assert cycle.remaining(resume, 5100) == 179900;
        cycle.cancel();
        assert !cycle.playingAtStartup(always, 6000);
        assert !cycle.wake(true, 6000);
        assert cycle.remaining(resume, 6000) == -1;
        cycle = new Autoplay();
        cycle.boot(11, 10, false, true, 100);
        assert cycle.remaining(always, 100) == -1;
        assert cycle.wake(true, 200);
        assert cycle.remaining(resume, 201) == 179999;
        // A preselected card alone must not claim the first audio session.
        String lite = MediaPackages.LITE;
        assert cycle.playingAtStartup(always, 220);
        assert !cycle.confirmPlaying(lite, 220);
        cycle.consumePlay();
        cycle.sentPlay(lite, 300);
        assert !cycle.playingAtStartup(always, 300);
        assert cycle.confirmPlaying(lite, 2100);
        assert !cycle.confirmPlaying(lite, 7300);
        assert cycle.remaining(always, 7300) == -1;

        cycle.sentPlay(lite, 8000);
        assert !cycle.confirmPlaying(MediaPackages.SPOTIFY, 8200);
        assert !cycle.confirmPlaying(lite, 8400);
        cycle.sentPlay(lite, 9000);
        cycle.cancel(); // Manual source change before PLAYING.
        assert !cycle.confirmPlaying(lite, 9500);
        cycle.sentPlay(lite, 10000);
        cycle.sleep();
        assert cycle.wake(true, 10100);
        assert !cycle.confirmPlaying(lite, 10300);
        cycle.sentPlay(lite, 11000);
        assert !cycle.confirmPlaying(lite, 26001);
        cycle.sentPlay(lite, 27000);
        cycle.cancelConfirmation(); // Settings changed while waiting for the session.
        assert !cycle.confirmPlaying(lite, 27100);
        System.out.println("Autoplay selection, boot, wake, cancellation, delay and confirmation passed");
    }
}
