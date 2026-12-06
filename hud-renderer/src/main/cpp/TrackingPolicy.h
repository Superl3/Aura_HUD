#pragma once
#include <cstdint>
#include <optional>

namespace hud {
template<class Result> inline bool xrLoss(Result result,Result pending,Result sessionLost,Result instanceLost) {
    return result==pending || result==sessionLost || result==instanceLost;
}
// One native session, no automatic recreate. READY starts only once per
// running interval; STOPPING ends only once, then waits for runtime READY.
enum class SessionEvent { Ready, Stopping, Exiting, Loss, Other };
enum class SessionDisposition { Continue, Exit, RuntimeLoss };
class SessionCycle {
    bool running_=false;
    bool everStarted_=false;
public:
    bool running() const { return running_; }
    bool awaitingInitialReady() const { return !everStarted_; }
    template<class Begin,class End,class Suspend,class Retire>
    SessionDisposition event(SessionEvent state,bool active,bool exitSent,
                             Begin begin,End end,Suspend suspend,Retire retire) {
        switch (state) {
        case SessionEvent::Ready:
            if (running_) break;
            if (!active || exitSent) return SessionDisposition::Exit;
            begin();
            running_=everStarted_=true;
            break;
        case SessionEvent::Stopping:
            suspend();
            if (running_) {
                end();
                running_=false;
            }
            if (!active || exitSent) return SessionDisposition::Exit;
            break;
        case SessionEvent::Exiting:
            retire();
            return SessionDisposition::Exit;
        case SessionEvent::Loss:
            retire();
            return SessionDisposition::RuntimeLoss;
        case SessionEvent::Other:
            break;
        }
        return SessionDisposition::Continue;
    }
};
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
