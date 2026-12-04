#pragma once
#include <cstdint>
#include <optional>

namespace hud {
// End old generation on notification; do not re-establish neutral tracking in
// old LOCAL before the most recent announced changeTime.
class LocalResetGate {
    std::optional<std::int64_t> pending_;
public:
    void change(std::int64_t time) {
        if (!pending_ || time > *pending_) pending_=time;
    }
    bool allow(std::int64_t predicted) {
        if (pending_ && predicted < *pending_) return false;
        pending_.reset();
        return true;
    }
};
inline bool handsSupported(bool local,bool extension,bool system,bool entryPoints) {
    return local && extension && system && entryPoints;
}
inline bool maySample(bool focused,bool workerActive,std::int64_t epoch,int permissions) {
    return focused && workerActive && epoch>=0 && permissions>=0;
}
inline bool generationChanged(std::int64_t priorEpoch,int priorPermissions,
                              std::int64_t epoch,int permissions) {
    return priorEpoch!=epoch || priorPermissions!=permissions;
}
// A successful instance destruction implicitly destroys its child sessions.
// If destruction of the instance is unconfirmed, conservatively quarantine ownership.
inline bool ownerTeardownConfirmed(bool instanceCreated,bool instanceDestroyed,
                                   bool sessionCreated,bool sessionDestroyed) {
    if (instanceCreated) return instanceDestroyed;
    return !sessionCreated || sessionDestroyed;
}
} // namespace hud
