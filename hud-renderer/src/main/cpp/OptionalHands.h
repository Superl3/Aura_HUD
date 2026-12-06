#pragma once
#include <array>
namespace hud {
// Worker-confined child handles. Failed destroy quarantines the child until
// parent teardown; never reuse it or repeatedly call the failing operation.
template<class Handle> class OptionalHands {
    std::array<Handle,2> handles_{};
    bool supported_=false;
    bool quarantined_=false;
    bool retryable_=false;
    unsigned rearms_=0;
public:
    void configure(bool supported) { supported_=supported; }
    bool supported() const { return supported_; }
    void failureMayRetry(bool retryable) { retryable_=retryable; }
    // Called only after a successful fresh xrBeginSession. Never resurrect
    // unsupported capabilities or handles whose destruction is unconfirmed.
    bool rearm() {
        if (supported_ || quarantined_ || !retryable_ || rearms_>=2 ||
            handles_[0] || handles_[1]) return false;
        ++rearms_;
        retryable_=false;
        supported_=true;
        return true;
    }
    template<class Destroy> void suspend(Destroy destroy) {
        if (quarantined_) return;
        for (auto& h:handles_) {
            if (!h) continue;
            if (destroy(h)) h=Handle{};
            else { supported_=false; quarantined_=true; }
        }
    }
    template<class Create,class Destroy> bool ensure(Create create,Destroy destroy) {
        if (!supported_) return false;
        for (int i=0;i<2;++i) {
            if (handles_[i]) continue;
            Handle h{};
            if (!create(i,h) || !h) {
                supported_=false;
                suspend(destroy);
                return false;
            }
            handles_[i]=h;
        }
        return true;
    }
    template<class Locate,class Destroy> bool locate(int i,Locate locate,Destroy destroy) {
        if (!supported_) return false;
        if (locate(handles_[i])) return true;
        supported_=false;
        suspend(destroy);
        return false;
    }
    // One best-effort pass during teardown, including quarantined handles.
    template<class Destroy> void cleanup(Destroy destroy) {
        for (auto& h:handles_) if (h && destroy(h)) h=Handle{};
    }
};
} // namespace hud
