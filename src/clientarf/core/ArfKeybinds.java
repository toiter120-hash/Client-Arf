package clientarf.core;

import arc.Core;
import arc.input.KeyCode;
import mindustry.Vars;

/**
 * Non-intrusive keyboard shortcuts for Client-Arf.
 * Uses CapsLock for the FD-style panel and Alt/Ctrl chords so vanilla Mindustry controls are never disrupted.
 */
public final class ArfKeybinds {
    public interface Actions {
        void togglePanel();
        void toggleTurretRanges(boolean ally, boolean inverted, boolean overdrives);
        void toggleAutoBuild();
        void toggleAutoMine();
        void toggleAutoTransfer();
        void toggleAutoShoot();
        void stopAutopilot();
        void openBlockFinder();
        void openLogicSearch();
        void openUnitPicker();
        void openActionLog();
        void openCommandPrompt();
        void toggleHistoryOverlay();
        void toggleDeathMarkers();
        void toggleNoSlide();
        void jumpChatCoords(boolean previous);
        void startAutoDrill();
        void startProdAnalyzer();
        void toggleTransportScan();
        void toggleQuickSchems();
        void toggleMenderZones();
        void toggleLogicUnitLines();
        void toggleFreeCamera();
        void toggleMassDrivers();
        void resetCamera();
        void directMoveToCursor();
    }

    private ArfKeybinds() {}

    public static void update(Actions actions) {
        if (!Vars.state.isGame() || actions == null) return;
        if (ArfUtils.isTyping()) return;

        boolean shift = Core.input.shift();
        boolean ctrl = Core.input.ctrl();
        boolean alt = Core.input.alt();

        // Z (без Alt/Ctrl/Shift): прямое движение/поиск пути к курсору (игнорирует автопилоты и блокировки)
        if (!alt && !ctrl && !shift && Core.input.keyTap(KeyCode.z)) {
            actions.directMoveToCursor();
            return;
        }

        // CapsLock: toggle Client-Arf HUD panel (classic FD bind)
        if (Core.input.keyTap(KeyCode.capsLock)) {
            actions.togglePanel();
            return;
        }

        // Ctrl + F: Block Finder; Ctrl + Shift + F: Processor Code Search
        if (ctrl && Core.input.keyTap(KeyCode.f)) {
            if (shift) actions.openLogicSearch();
            else actions.openBlockFinder();
            return;
        }

        // Ctrl + K: Client-Arf Command Bar
        if (ctrl && Core.input.keyTap(KeyCode.k)) {
            actions.openCommandPrompt();
            return;
        }

        // Alt + F: Toggle Free Camera (leave unit parked, move camera with WASD; Shift = faster + unit follows camera)
        if (alt && Core.input.keyTap(KeyCode.f)) {
            actions.toggleFreeCamera();
            return;
        }

        // Alt + J: Toggle Mass Driver (catapult) link lines
        if (alt && Core.input.keyTap(KeyCode.j)) {
            actions.toggleMassDrivers();
            return;
        }

        // Alt + R: Turret / Overdrive ranges (Shift = Overdrives, Ctrl = Inverted, Alt alone = Enemy)
        if (alt && Core.input.keyTap(KeyCode.r)) {
            if (shift) actions.toggleTurretRanges(false, false, true);
            else if (ctrl) actions.toggleTurretRanges(false, true, false);
            else actions.toggleTurretRanges(false, false, false);
            return;
        }
        if (alt && Core.input.keyTap(KeyCode.y)) {
            actions.toggleTurretRanges(true, false, false);
            return;
        }

        // Alt + E: Toggle Mender / RegenProjector MI2 shader zones
        if (alt && Core.input.keyTap(KeyCode.e)) {
            actions.toggleMenderZones();
            return;
        }

        // Alt + V: Toggle Logic Processor-to-Unit lines
        if (alt && Core.input.keyTap(KeyCode.v)) {
            actions.toggleLogicUnitLines();
            return;
        }

        // Alt + G: Jump camera to latest coordinates from chat (Shift = cycle previous)
        if (alt && Core.input.keyTap(KeyCode.g)) {
            actions.jumpChatCoords(shift);
            return;
        }

        // Alt + D: Auto-Drill Placer
        if (alt && Core.input.keyTap(KeyCode.d)) {
            actions.startAutoDrill();
            return;
        }

        // Alt + A: Production Analyzer area selection
        if (alt && Core.input.keyTap(KeyCode.a)) {
            actions.startProdAnalyzer();
            return;
        }

        // Alt + L: Toggle Transport Scan
        if (alt && Core.input.keyTap(KeyCode.l)) {
            actions.toggleTransportScan();
            return;
        }

        // Alt + Z: Toggle Quick Schematics HUD
        if (alt && Core.input.keyTap(KeyCode.z)) {
            actions.toggleQuickSchems();
            return;
        }

        // Alt + B: Auto-Build
        if (alt && Core.input.keyTap(KeyCode.b)) {
            actions.toggleAutoBuild();
            return;
        }

        // Alt + M: Auto-Mine
        if (alt && Core.input.keyTap(KeyCode.m)) {
            actions.toggleAutoMine();
            return;
        }

        // Alt + T: Auto-Transfer
        if (alt && Core.input.keyTap(KeyCode.t)) {
            actions.toggleAutoTransfer();
            return;
        }

        // Alt + Q: Auto-Shoot
        if (alt && Core.input.keyTap(KeyCode.q)) {
            actions.toggleAutoShoot();
            return;
        }

        // Alt + S: Toggle No Unit Slide (instant stop)
        if (alt && Core.input.keyTap(KeyCode.s)) {
            actions.toggleNoSlide();
            return;
        }

        // Alt + X: Stop autopilot & reset camera spectate
        if (alt && Core.input.keyTap(KeyCode.x)) {
            actions.stopAutopilot();
            return;
        }

        // Alt + U: Quick Unit Picker
        if (alt && Core.input.keyTap(KeyCode.u)) {
            actions.openUnitPicker();
            return;
        }

        // Alt + P: Action History & Anti-Grief Log
        if (alt && Core.input.keyTap(KeyCode.p)) {
            actions.openActionLog();
            return;
        }

        // Alt + H: Toggle History / Death Markers overlay
        if (alt && Core.input.keyTap(KeyCode.h)) {
            if (shift) actions.toggleDeathMarkers();
            else actions.toggleHistoryOverlay();
            return;
        }

        // Alt + C: Reset camera to player
        if (alt && Core.input.keyTap(KeyCode.c)) {
            actions.resetCamera();
        }
    }
}
