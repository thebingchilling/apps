package com.android.networkstack.tethering;

import java.util.ArrayList;
import java.util.List;

/** Shaped like Android's. */
public class Tethering {
    public static class TetherMainSM {
        static final int CMD_UPSTREAM_CHANGED = 327683;

        public final List<Integer> messages = new ArrayList<>();
        public int hardwareStops = 0;
        private final OffloadWrapper mOffload = new OffloadWrapper();

        public final void sendMessage(int what) {
            messages.add(what);
        }

        protected void setUpstreamNetwork(UpstreamNetworkState ns) {}

        class OffloadWrapper {
            public void stop() {
                hardwareStops++;
            }
        }
    }
}
