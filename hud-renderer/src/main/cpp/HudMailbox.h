#pragma once
#include <cstdint>
#include <memory>
#include <mutex>
#include <vector>
#include <cmath>
#include <array>
#include <chrono>
#ifdef __ANDROID__
#include <time.h>
#endif

namespace hud {
constexpr int width = 1024;
constexpr int height = 512;
constexpr std::size_t byteCount = width * height * 4;
using Pixels = std::vector<std::uint8_t>;
struct Snapshot {
    std::shared_ptr<const Pixels> pixels;
    std::uint64_t revision = 0;
    std::uint64_t hideEpoch = 0;
    std::int64_t preview = 0;
    float y = 0.13f;
    float scale = 1.f;
};

// One reserved worker owns all XR resources until finish(), not merely until
// cancel(). Old activity callbacks can neither cancel nor publish to a new run.
class Mailbox {
    std::mutex mutex_;
    std::int64_t generation_ = 0, owner_ = 0;
    bool cancelled_ = false, entered_ = false;
    Snapshot state_;
    using PresentationClock = std::chrono::steady_clock;
    // 250 ms freshness bound for a stalled frame/event loop. Never claim
    // actual optical visibility; only recent successful focused submission.
    static constexpr auto receiptMaxAge=std::chrono::milliseconds(250);
    static PresentationClock::time_point presentationNow() {
#ifdef __ANDROID__
        // Include deep sleep so a receipt cannot survive a suspended device.
        timespec ts{};
        if (clock_gettime(CLOCK_BOOTTIME,&ts)!=0) return {};
        return PresentationClock::time_point(std::chrono::duration_cast<PresentationClock::duration>(
            std::chrono::seconds(ts.tv_sec)+std::chrono::nanoseconds(ts.tv_nsec)));
#else
        return PresentationClock::now();
#endif
    }
    std::int64_t requestedPreview_=0, presentedPreview_=0;
    std::int64_t receiptSerial_=0;
    PresentationClock::time_point submittedAt_{};
    void revokeReceipt() { presentedPreview_=0; submittedAt_={}; }
    bool recent(PresentationClock::time_point now) const {
        return presentedPreview_!=0 && now!=PresentationClock::time_point{} &&
            submittedAt_!=PresentationClock::time_point{} && now>=submittedAt_ && now-submittedAt_<=receiptMaxAge;
    }
    // Two reusable CPU buffers. Never overwrite a published or in-flight snapshot.
    // If both are held by readers, use a transient buffer instead of blocking.
    std::array<std::shared_ptr<Pixels>,2> pool_;
public:
    std::int64_t begin() {
        std::lock_guard<std::mutex> lock(mutex_);
        if (owner_) return 0;
        owner_ = ++generation_;
        cancelled_ = entered_ = false;
        state_ = {};
        requestedPreview_=0;
        revokeReceipt();
        return owner_;
    }
    bool enter(std::int64_t token) {
        std::lock_guard<std::mutex> lock(mutex_);
        if (!token || owner_ != token || entered_) return false;
        entered_ = true;
        return true;
    }
    bool owns(std::int64_t token) {
        std::lock_guard<std::mutex> lock(mutex_);
        return token && owner_==token;
    }
    bool active(std::int64_t token) {
        std::lock_guard<std::mutex> lock(mutex_);
        return token && owner_ == token && !cancelled_;
    }
    std::shared_ptr<Pixels> acquireWritable(std::int64_t token) {
        std::lock_guard<std::mutex> lock(mutex_);
        if (!token || owner_!=token || cancelled_) return {};
        for (auto& slot:pool_) {
            if (!slot) slot=std::make_shared<Pixels>(byteCount);
            if (slot.use_count()==1) return slot;
        }
        return std::make_shared<Pixels>(byteCount);
    }
    // Synchronous desired-preview fence. Replacement clears old pixels and
    // invalidates all in-flight receipts before asynchronous raster begins.
    bool requestPreview(std::int64_t token,std::int64_t preview) {
        std::lock_guard<std::mutex> lock(mutex_);
        if (!token || owner_!=token || cancelled_ || preview<0) return false;
        if (requestedPreview_==preview) return true;
        requestedPreview_=preview;
        revokeReceipt();
        state_.pixels.reset();
        state_.preview=0;
        ++state_.revision;
        ++state_.hideEpoch;
        return true;
    }
    bool publish(std::int64_t token, std::shared_ptr<const Pixels> pixels,std::int64_t preview=0) {
        std::lock_guard<std::mutex> lock(mutex_);
        if (!token || owner_ != token || cancelled_ ||
            preview!=requestedPreview_ || (pixels && pixels->size() != byteCount)) return false;
        if (!pixels) {
            revokeReceipt();
            if (!state_.pixels) return true;
            ++state_.hideEpoch;
        }
        state_.preview=pixels?preview:0;
        state_.pixels = std::move(pixels);
        ++state_.revision;
        return true;
    }
    void invalidatePresentation(std::int64_t token) {
        std::lock_guard<std::mutex> lock(mutex_);
        if (token && owner_==token) revokeReceipt();
    }
    // Called only after xrEndFrame returns XR_SUCCESS for an actual focused
    // nonzero layer. If hide/replacement/cancel raced with xrEndFrame, reject.
    void submitted(std::int64_t token,std::int64_t preview,std::uint64_t hideEpoch,
                   PresentationClock::time_point now=presentationNow()) {
        std::lock_guard<std::mutex> lock(mutex_);
        if (!token || owner_!=token || cancelled_) return;
        if (now==PresentationClock::time_point{} || !preview || preview!=requestedPreview_ || preview!=state_.preview ||
            !state_.pixels || hideEpoch!=state_.hideEpoch) {
            revokeReceipt();
            return;
        }
        if (presentedPreview_!=preview || !recent(now)) ++receiptSerial_;
        presentedPreview_=preview;
        submittedAt_=now;
    }
    std::int64_t presentationReceipt(std::int64_t token,std::int64_t preview,
                      PresentationClock::time_point now=presentationNow()) {
        std::lock_guard<std::mutex> lock(mutex_);
        if (!token || owner_!=token || cancelled_ || !preview ||
            preview!=requestedPreview_ || preview!=presentedPreview_ ||
            !state_.pixels || state_.preview!=preview || !recent(now)) return 0;
        return receiptSerial_;
    }
    bool place(std::int64_t token, float y, float scale) {
        std::lock_guard<std::mutex> lock(mutex_);
        if (!token || owner_ != token || cancelled_ || !std::isfinite(y) ||
            !std::isfinite(scale) || std::abs(y) > .13f || scale < .65f || scale > 1.25f)
            return false;
        state_.y = y; state_.scale = scale;
        return true;
    }
    Snapshot read(std::int64_t token) {
        std::lock_guard<std::mutex> lock(mutex_);
        if (!token || owner_ != token || cancelled_) return {};
        return state_;
    }
    void cancel(std::int64_t token) {
        std::lock_guard<std::mutex> lock(mutex_);
        if (token && owner_ == token) {
            cancelled_ = true;
            revokeReceipt();
            state_.pixels.reset();
        }
    }
    void finish(std::int64_t token) {
        std::lock_guard<std::mutex> lock(mutex_);
        if (token && owner_ == token) {
            state_ = {};
            requestedPreview_=0;
            revokeReceipt();
            pool_ = {};
            owner_ = 0;
        }
    }
};
inline bool needsUpload(const Snapshot& s, std::uint64_t uploaded) {
    return s.pixels && s.revision != uploaded;
}
inline bool submitLayer(bool shouldRender, bool exiting, const Snapshot& s,
                        std::uint64_t uploaded) {
    return shouldRender && !exiting && s.pixels && s.revision == uploaded;
}
// Only a continuously visible revision may reuse an uploaded image. A hide
// followed by show is still a barrier, even if both arrive during upload.
struct UploadedRevision {
    std::uint64_t revision=0, hideEpoch=0;
    std::int64_t preview=0;
    void record(const Snapshot& snapshot) {
        revision=snapshot.revision; hideEpoch=snapshot.hideEpoch; preview=snapshot.preview;
    }
    bool draw(bool allowed,const Snapshot& latest) const {
        return allowed && revision!=0 && latest.pixels && latest.hideEpoch==hideEpoch;
    }
};
// The real render loop uses this boundary for xrEndFrame. Only a successful
// eligible frame may create/refresh a receipt; exceptions/zero layers revoke.
template<class EndFrame,class Result>
Result finishPresentedFrame(Mailbox& mailbox,std::int64_t token,
                            const UploadedRevision& uploaded,bool eligible,
                            EndFrame endFrame,Result success) {
    if (!eligible) mailbox.invalidatePresentation(token);
    try {
        const Result result=endFrame();
        if (eligible && result==success)
            mailbox.submitted(token,uploaded.preview,uploaded.hideEpoch);
        else mailbox.invalidatePresentation(token);
        return result;
    } catch (...) {
        mailbox.invalidatePresentation(token);
        throw;
    }
}
enum class Blend { Unavailable, Additive, Alpha };
inline Blend selectBlend(bool additive, bool alpha) {
    return additive ? Blend::Additive : alpha ? Blend::Alpha : Blend::Unavailable;
}
} // namespace hud
