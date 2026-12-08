package com.alien.common.gameplay.hive.structure.carve;

import com.blib.api.common.data_sync.v1.DataAccessor;

/**
 * A caste that can be rostered onto hive construction (digging, placing, repairs): drones and runners. It exposes its
 * synced crew gait, set on the server and read by each caste's animator, since animation dispatch is client-only.
 */
public interface CarveWorker {

    /** Synced crew gait: 0 = not on a crew, 1 = digging, 2 = placing. */
    DataAccessor<Integer> carveDigMode();
}
