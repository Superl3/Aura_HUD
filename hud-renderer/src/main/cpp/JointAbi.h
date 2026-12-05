#pragma once
#include <array>
#include <cstddef>
#include <cstdint>
#include <limits>
namespace hud {
// v1 prefix remains HEAD, L_THUMB, L_INDEX, R_THUMB, R_INDEX.
// v2 sidecar is left then right, each in XR_HAND_JOINT_SET_DEFAULT_EXT order.
// No raw runtime handles, radii, velocities or previous-frame fallback.
constexpr int legacyPoseCount=5;
constexpr int jointCount=26;
constexpr int handCount=2;
constexpr int fullPoseCount=jointCount*handCount;
constexpr int poseWidth=7;
constexpr int thumbTip=5, indexTip=10;
constexpr int jointSlot(int hand,int joint) { return hand*jointCount+joint; }
template<class Flag,class Value,std::size_t N,class Pose>
void packPose(std::array<Flag,N>& flags,std::array<Value,N*poseWidth>& values,
              int slot,std::uint64_t bits,const Pose& pose) {
    flags[slot]=static_cast<Flag>(bits&15);
    const int at=slot*poseWidth;
    const auto nan=std::numeric_limits<Value>::quiet_NaN();
    for(int i=0;i<poseWidth;++i) values[at+i]=nan;
    if(bits&2) {
        values[at]=pose.position.x; values[at+1]=pose.position.y; values[at+2]=pose.position.z;
    }
    if(bits&1) {
        values[at+3]=pose.orientation.x; values[at+4]=pose.orientation.y;
        values[at+5]=pose.orientation.z; values[at+6]=pose.orientation.w;
    }
}
}
