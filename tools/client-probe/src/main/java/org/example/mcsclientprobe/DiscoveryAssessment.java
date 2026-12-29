package org.example.mcsclientprobe;

/** A source-level gate assessment, never a replacement for real SDK route selection. */
final class DiscoveryAssessment {
    enum Result { NOT_VISIBLE, METADATA_REJECTED, NEW_ROUTE_PRIVILEGE_REQUIRED, CANDIDATE_UNVERIFIED }

    static Result assess(boolean visible, long version, boolean openPush,
                         boolean newRoute, boolean systemApp, int uid) {
        if (!visible) return Result.NOT_VISIBLE;
        if (version < 1019 || !openPush) return Result.METADATA_REJECTED;
        if (newRoute && !systemApp && uid != 1000) return Result.NEW_ROUTE_PRIVILEGE_REQUIRED;
        return Result.CANDIDATE_UNVERIFIED;
    }
}
