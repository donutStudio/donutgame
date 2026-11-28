package com.donutsforlife11.doppelganger;

import java.util.UUID;
import com.donutsforlife11.donutgame.api.entity.npc.GameNpc;
import com.donutsforlife11.donutgame.api.map.GameLocation;

// one townsperson All state transitions are owned by the manager
public final class DoppelgangerNpc {
    final GameNpc entity;
    DoppelgangerNpcState state = DoppelgangerNpcState.IDLE;
    GameLocation destination;
    GameLocation reservedJob;
    UUID follower;
    int untilTick;
    int nextReconsiderTick;
    long revision;

    DoppelgangerNpc(GameNpc entity) {
        this.entity = entity;
    }

    public GameNpc entity() {
        return entity;
    }

    public DoppelgangerNpcState state() {
        return state;
    }

    void transition(DoppelgangerNpcState next) {
        // invalidate callbacks before cancelling navigation; no activity owns a separate scheduler
        revision++;
        entity.controller().onNavigationSuccess(null);
        entity.controller().onNavigationFail(null);
        entity.controller().cancelNavigation();
        entity.controller().resume();
        state = next;
        destination = null;
        follower = null;
        untilTick = 0;
    }
}
