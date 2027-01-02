package ru.wancheez.b216widgets;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import ru.wancheez.b216widgets.WidgetSpec.Block;
import ru.wancheez.b216widgets.WidgetSpec.Kind;

/** Layout changes are isolated from the saved catalog until the user presses Save. */
final class WidgetEditor {
    private final ArrayDeque<WidgetSpec> history = new ArrayDeque<>();
    private WidgetSpec draft;

    WidgetEditor(WidgetSpec original) { draft = original.copy(false); }
    WidgetSpec card() { return draft; }

    static List<WidgetSpec> templates() {
        WidgetSpec drive = new WidgetSpec();
        drive.name = "Поездка";
        drive.add(Kind.chargeRange, 0, 2, "Заряд и запас хода");
        drive.add(Kind.temperatures, 2, 2, "Салон и улица");
        drive.add(Kind.tripSummary, 4, 2, "За поездку");
        drive.add(Kind.tripConsumption, 6, 2, "Средний расход");

        WidgetSpec comfort = new WidgetSpec();
        comfort.name = "Комфорт";
        comfort.add(Kind.setTemp, 0, 2, "Температура водителя");
        comfort.add(Kind.temperatures, 2, 2, "Салон и улица");
        comfort.add(Kind.heatDriver, 4, 1, "Водитель");
        comfort.add(Kind.heatPassenger, 5, 1, "Пассажир");
        comfort.add(Kind.recycle, 6, 1, "Рециркуляция");
        comfort.add(Kind.defrost, 7, 1, "Обогрев стекла");

        WidgetSpec morning = new WidgetSpec();
        morning.name = "Утро";
        morning.add(Kind.clock, 0, 2, "Время");
        morning.add(Kind.compactForecast, 2, 2, "Ближайшие часы");
        morning.add(Kind.chargeRange, 4, 2, "Заряд и запас хода");
        morning.add(Kind.cabin, 6, 1, "В салоне");
        morning.add(Kind.outside, 7, 1, "На улице");

        WidgetSpec music = new WidgetSpec();
        music.name = "Музыка";
        music.add(Kind.cover, 0, 1, "Обложка");
        music.add(Kind.track, 1, 3, "Сейчас играет");
        music.add(Kind.source, 4, 1, "Источник");
        music.add(Kind.prevTrack, 5, 1, "Назад");
        music.add(Kind.playPause, 6, 1, "Пуск / пауза");
        music.add(Kind.nextTrack, 7, 1, "Вперёд");

        WidgetSpec energy = WidgetSpec.builtIn(CardLayout.ENERGY).copy(true);
        energy.name = "Энергия";
        WidgetSpec wipers = WidgetSpec.builtIn(CardLayout.WIPERS).copy(true);
        wipers.name = "Дворники";
        return List.of(drive, comfort, morning, music, energy, wipers);
    }

    boolean canUndo() { return !history.isEmpty(); }
    void undo() { if (canUndo()) draft = history.pop(); }

    private void checkpoint() {
        if (history.size() >= 32) history.removeFirst();
        history.push(draft.copy(false));
    }

    // Replacement always keeps the original footprint, even on a full grid.
    Block candidate(int pos, Kind kind) {
        Block old = draft.at(pos);
        Block next = new Block(kind, old == null ? pos : old.pos);
        if (old != null) {
            next.width = old.width;
            next.height = old.height;
        }
        return draft.fits(next, old) ? next : null;
    }

    List<Block> sizes(Block block) {
        List<Block> choices = new ArrayList<>();
        for (int w = block.kind.min; w <= 4; w++)
            for (int h = 1; h <= 2; h++) {
                Block option = new Block(block);
                option.width = w;
                option.height = h;
                if (draft.fits(option, block)) choices.add(option);
            }
        return choices;
    }

    boolean put(Block next) {
        Block old = draft.at(next.pos);
        if ((old != null && old.pos != next.pos) || !draft.fits(next, old)) return false;
        checkpoint();
        if (old == null) draft.blocks.add(next);
        else draft.blocks.set(draft.blocks.indexOf(old), next);
        return true;
    }

    void remove(Block block) {
        if (!draft.blocks.contains(block)) return;
        checkpoint();
        draft.blocks.remove(block);
    }

    boolean canMove(Block block, int pos) {
        if (pos < 0 || pos >= 8 || !draft.blocks.contains(block) || block.pos == pos) return false;
        Block target = draft.at(pos);
        if (target != null && target != block)
            return block.width == target.width && block.height == target.height;
        Block moved = new Block(block);
        moved.pos = pos;
        return draft.fits(moved, block);
    }

    // A drag is anchored at the finger, which may be over any cell of a wide block.
    // Prefer a swap on occupied targets. Never displace a third block to make space.
    int dropPosition(Block from, int touched) {
        Block target = draft.at(touched);
        if (target != null && target != from) return canMove(from, touched) ? target.pos : -1;
        Block probe = new Block(from);
        for (int p = touched; p >= 0; p--) {
            probe.pos = p;
            if (probe.covers(touched) && draft.fits(probe, from)) return p;
        }
        return -1;
    }

    boolean move(Block block, int pos) {
        if (!canMove(block, pos)) return false;
        Block target = draft.at(pos);
        checkpoint();
        if (target == null || target == block) block.pos = pos;
        else {
            int from = block.pos;
            block.pos = target.pos;
            target.pos = from;
        }
        return true;
    }
}
