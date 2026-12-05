#pragma once
#include <cstdint>
#include <memory>
#include <mutex>
#include <vector>
#include <cmath>
#include <array>

namespace hud {
constexpr int width = 1024;
constexpr int height = 512;
constexpr std::size_t byteCount = width * height * 4;
using Pixels = std::vector<std::uint8_t>;
struct Snapshot {
    std::shared_ptr<const Pixels> pixels;
    std::uint64_t revision = 0;
    std::uint64_t hideEpoch = 0;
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
    bool publish(std::int64_t token, std::shared_ptr<const Pixels> pixels) {
        std::lock_guard<std::mutex> lock(mutex_);
        if (!token || owner_ != token || cancelled_ ||
            (pixels && pixels->size() != byteCount)) return false;
        if (!pixels && !state_.pixels) return true;
        if (!pixels) ++state_.hideEpoch;
        state_.pixels = std::move(pixels);
        ++state_.revision;
        return true;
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
            state_.pixels.reset();
        }
    }
    void finish(std::int64_t token) {
        std::lock_guard<std::mutex> lock(mutex_);
        if (token && owner_ == token) {
            state_ = {};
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
    void record(const Snapshot& snapshot) {
        revision=snapshot.revision; hideEpoch=snapshot.hideEpoch;
    }
    bool draw(bool allowed,const Snapshot& latest) const {
        return allowed && revision!=0 && latest.pixels && latest.hideEpoch==hideEpoch;
    }
};
enum class Blend { Unavailable, Additive, Alpha };
inline Blend selectBlend(bool additive, bool alpha) {
    return additive ? Blend::Additive : alpha ? Blend::Alpha : Blend::Unavailable;
}
} // namespace hud
