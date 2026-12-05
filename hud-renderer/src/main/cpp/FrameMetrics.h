#pragma once
#include <algorithm>
#include <cstdint>
namespace hud {
struct Timing {
    std::uint64_t count=0, totalNs=0, maxNs=0;
    void add(std::uint64_t ns) {
        ++count; totalNs+=ns; maxNs=std::max(maxNs,ns);
    }
    std::uint64_t meanUs() const { return count ? totalNs/count/1000 : 0; }
    std::uint64_t maxUs() const { return maxNs/1000; }
};
struct FrameMetrics {
    std::uint64_t frames=0, rendered=0, skipped=0, uploads=0, focused=0;
    Timing wait, begin, tracking, upload, end, period;
    void finish(bool layer,bool allowed,bool hasFocus,std::int64_t predictedPeriod) {
        ++frames;
        rendered+=layer; skipped+=!allowed; focused+=hasFocus;
        if(predictedPeriod>0) period.add(static_cast<std::uint64_t>(predictedPeriod));
    }
    bool reportDue() const { return frames>=300; }
};
inline bool maySubmit(bool runtimeShouldRender,bool visibleOrFocused,bool exiting) {
    return runtimeShouldRender && visibleOrFocused && !exiting;
}
}
