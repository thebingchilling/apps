package com.android.networkstack.tethering;

/** Shaped like Android's, with the short constructor calling the long one. */
public class TetheringConfiguration {
    private final boolean mEnableBpfOffload;

    public TetheringConfiguration(int id) {
        this(id, "");
    }

    public TetheringConfiguration(int id, String dependencies) {
        mEnableBpfOffload = id >= 0;
    }

    public boolean isBpfOffloadEnabled() {
        return mEnableBpfOffload;
    }
}
