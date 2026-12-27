package com.android.networkstack.tethering;

import android.net.LinkProperties;
import android.net.Network;
import android.net.NetworkCapabilities;

/** Shaped like Android's. */
public class UpstreamNetworkState {
    public final LinkProperties linkProperties;
    public final NetworkCapabilities networkCapabilities;
    public final Network network;

    public UpstreamNetworkState(
            LinkProperties linkProperties, NetworkCapabilities capabilities, Network network) {
        this.linkProperties = linkProperties;
        this.networkCapabilities = capabilities;
        this.network = network;
    }
}
