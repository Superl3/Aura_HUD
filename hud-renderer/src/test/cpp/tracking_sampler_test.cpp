// Exercise the actual NativeTracking.h against pinned OpenXR/NDK headers.
// The runtime/JNI endpoints are fault-injected; no device or loader required.
#include <jni.h>
#include <openxr/openxr.h>
#include <algorithm>
#include <array>
#include <cstdarg>
#include <cstdint>
#include <cstdlib>
#include <cstring>
#include <iostream>
#include <limits>
#include <stdexcept>
#include <type_traits>
#include <utility>
#include <vector>
#include "TrackingPolicy.h"
#include "OptionalHands.h"
#include "JointAbi.h"

#define CHECK(x) do { if (!(x)) { std::cerr << __LINE__ << " failed: " #x << '\n'; std::abort(); } } while(false)
template<class... Args> void log(const char*, Args...) {}
#define LOG(...) log(__VA_ARGS__)
void check(XrResult result,const char* op) {
    if (XR_FAILED(result) || result==XR_SESSION_LOSS_PENDING) throw std::runtime_error(op);
}
#define XR(x) check((x),#x)
void require(bool condition,const char* op) { if (!condition) throw std::runtime_error(op); }

namespace {
enum Method { Epoch=1, Permissions, Started, Ended, Frame, Full, Extended };
struct State {
    jlong epoch=7;
    jint permissions=3;
    int starts=0,ends=0,frames=0,creates=0,destroys=0,locates=0;
    bool head=false,hand=false;
    jint present=0;
    int failCreateAt=0,failDestroyAt=0,failLocateAt=0;
    int localCreates=0;
    XrResult localError=XR_SUCCESS;
    XrResult createError=XR_ERROR_LIMIT_REACHED, destroyError=XR_ERROR_RUNTIME_FAILURE,
             locateError=XR_ERROR_TIME_INVALID, headError=XR_SUCCESS;
} state;
template<class T> T handle(std::uintptr_t n) { return reinterpret_cast<T>(n); }
int id(jmethodID method) { return static_cast<int>(reinterpret_cast<std::uintptr_t>(method)); }
jmethodID getMethod(JNIEnv*,jclass,const char* name,const char*) {
    const char* names[]={"epoch","permissionMask","started","ended","frame","wantsFullJoints","frameExtended"};
    for(int i=0;i<7;++i) if(std::strcmp(names[i],name)==0) return handle<jmethodID>(i+1);
    return nullptr;
}
void callVoid(JNIEnv*,jobject,jmethodID method,va_list args) {
    if(id(method)==Started) {
        CHECK(va_arg(args,jlong)==state.epoch);
        state.head=va_arg(args,int)!=0; state.hand=va_arg(args,int)!=0;
        ++state.starts;
    } else { CHECK(id(method)==Ended); ++state.ends; }
}
jboolean callBoolean(JNIEnv*,jobject,jmethodID method,va_list args) {
    if(id(method)==Full) return JNI_FALSE;
    CHECK(id(method)==Frame);
    (void)va_arg(args,jlong);
    CHECK(va_arg(args,jlong)==state.epoch);
    CHECK(va_arg(args,jint)==state.permissions);
    state.present=va_arg(args,jint);
    ++state.frames;
    return JNI_TRUE;
}
using Table=std::remove_cv_t<std::remove_reference_t<decltype(*std::declval<JNIEnv>().functions)>>;
Table jniTable() {
    Table table{};
    table.ExceptionCheck=[](JNIEnv*) -> jboolean {return JNI_FALSE;};
    table.ExceptionClear=[](JNIEnv*) {};
    table.GetObjectClass=[](JNIEnv*,jobject) -> jclass {return handle<jclass>(1);};
    table.GetMethodID=getMethod;
    table.DeleteLocalRef=[](JNIEnv*,jobject) {};
    table.NewIntArray=[](JNIEnv*,jsize) -> jintArray {return handle<jintArray>(2);};
    table.NewFloatArray=[](JNIEnv*,jsize) -> jfloatArray {return handle<jfloatArray>(3);};
    table.CallLongMethodV=[](JNIEnv*,jobject,jmethodID m,va_list) -> jlong {CHECK(id(m)==Epoch);return state.epoch;};
    table.CallIntMethodV=[](JNIEnv*,jobject,jmethodID m,va_list) -> jint {CHECK(id(m)==Permissions);return state.permissions;};
    table.CallVoidMethodV=callVoid;
    table.CallBooleanMethodV=callBoolean;
    table.SetIntArrayRegion=[](JNIEnv*,jintArray,jsize,jsize,const jint*) {};
    table.SetFloatArrayRegion=[](JNIEnv*,jfloatArray,jsize,jsize,const jfloat*) {};
    return table;
}
XrResult XRAPI_CALL createHand(XrSession,const XrHandTrackerCreateInfoEXT*,XrHandTrackerEXT* out) {
    ++state.creates;
    if(state.creates==state.failCreateAt) return state.createError;
    *out=handle<XrHandTrackerEXT>(100+state.creates);
    return XR_SUCCESS;
}
XrResult XRAPI_CALL destroyHand(XrHandTrackerEXT hand) {
    CHECK(hand!=XR_NULL_HANDLE);
    ++state.destroys;
    return state.destroys==state.failDestroyAt?state.destroyError:XR_SUCCESS;
}
XrResult XRAPI_CALL locateHand(XrHandTrackerEXT,const XrHandJointsLocateInfoEXT*,XrHandJointLocationsEXT* out) {
    ++state.locates;
    if(state.locates==state.failLocateAt) return state.locateError;
    out->isActive=XR_FALSE;
    return XR_SUCCESS;
}
}
extern "C" {
XRAPI_ATTR XrResult XRAPI_CALL xrGetInstanceProcAddr(XrInstance,const char* name,PFN_xrVoidFunction* out) {
    if(!std::strcmp(name,"xrCreateHandTrackerEXT")) *out=reinterpret_cast<PFN_xrVoidFunction>(createHand);
    else if(!std::strcmp(name,"xrDestroyHandTrackerEXT")) *out=reinterpret_cast<PFN_xrVoidFunction>(destroyHand);
    else if(!std::strcmp(name,"xrLocateHandJointsEXT")) *out=reinterpret_cast<PFN_xrVoidFunction>(locateHand);
    else return XR_ERROR_FUNCTION_UNSUPPORTED;
    return XR_SUCCESS;
}
XRAPI_ATTR XrResult XRAPI_CALL xrEnumerateReferenceSpaces(XrSession,uint32_t capacity,uint32_t* count,XrReferenceSpaceType* spaces) {
    *count=1;
    if(capacity) spaces[0]=XR_REFERENCE_SPACE_TYPE_LOCAL;
    return XR_SUCCESS;
}
XRAPI_ATTR XrResult XRAPI_CALL xrCreateReferenceSpace(XrSession,const XrReferenceSpaceCreateInfo*,XrSpace* out) {
    ++state.localCreates;
    if (state.localError!=XR_SUCCESS) return state.localError;
    *out=handle<XrSpace>(10);
    return XR_SUCCESS;
}
XRAPI_ATTR XrResult XRAPI_CALL xrDestroySpace(XrSpace) { return XR_SUCCESS; }
XRAPI_ATTR XrResult XRAPI_CALL xrLocateSpace(XrSpace,XrSpace,XrTime,XrSpaceLocation* out) {
    out->locationFlags=XR_SPACE_LOCATION_ORIENTATION_VALID_BIT | XR_SPACE_LOCATION_ORIENTATION_TRACKED_BIT;
    out->pose.orientation.w=1;
    return state.headError;
}
}

#include "NativeTracking.h"
namespace {
template<class Body> void scenario(Body body, XrResult initialLocal=XR_SUCCESS) {
    state={};
    state.localError=initialLocal;
    auto table=jniTable();
    JNIEnv env{&table};
    TrackingSampler sampler(&env,handle<jobject>(1));
    sampler.initialize(handle<XrInstance>(1),handle<XrSession>(2),handle<XrSpace>(3),true,true);
    body(sampler);
    sampler.end();
}
}
int main() {
    // R4-03 actual LOCAL initialization, not a substitute state machine.
    scenario([](TrackingSampler& s) {
        s.sample(10,true,true);
        CHECK(!state.head && !state.hand && state.localCreates==1);
        state.localError=XR_SUCCESS;
        s.suspend(); s.sample(11,true,true);
        CHECK(!state.head && !state.hand && state.localCreates==1);
        s.suspend(); s.sessionBegan(); s.sample(12,true,true);
        CHECK(state.head && state.hand && state.localCreates==2 && state.creates==2);
        s.suspend(); s.sessionBegan(); s.sample(13,true,true);
        CHECK(state.localCreates==2 && state.hand);
    },XR_ERROR_RUNTIME_FAILURE);
    scenario([](TrackingSampler& s) {
        for(int i=0;i<4;++i) {s.suspend();s.sessionBegan();s.sample(10+i,true,true);}
        CHECK(state.localCreates==3 && !state.head && !state.hand);
    },XR_ERROR_RUNTIME_FAILURE);
    scenario([](TrackingSampler& s) {
        state.localError=XR_SUCCESS;
        s.suspend(); s.sessionBegan(); s.sample(11,true,true);
        CHECK(state.localCreates==1 && !state.head && !state.hand);
    },XR_ERROR_REFERENCE_SPACE_UNSUPPORTED);
    // Partial creation fails with a real OpenXR result. Head still delivers.
    scenario([](TrackingSampler& s) {
        state.failCreateAt=2;
        s.sample(10,true,true);
        CHECK(state.creates==2 && state.destroys==1 && state.starts==1 && state.head && !state.hand);
        CHECK(state.frames==1 && state.present==1);
        s.sample(11,true,true);
        CHECK(state.creates==2 && state.frames==2 && state.locates==0);
    });
    scenario([](TrackingSampler& s) {
        s.sample(10,true,true);
        CHECK(state.hand && state.frames==1 && state.locates==2);
        state.failLocateAt=4;
        s.sample(11,true,true);
        CHECK(state.ends==1 && state.frames==1 && state.destroys==2);
        s.sample(12,true,true);
        CHECK(state.starts==2 && state.head && !state.hand && state.frames==2 && state.present==1);
        CHECK(state.locates==4);
    });
    scenario([](TrackingSampler& s) {
        s.sample(10,true,true);
        state.failDestroyAt=1;
        s.sample(11,false,true);
        CHECK(state.ends==1 && state.destroys==2 && state.frames==1);
        s.sample(12,false,true);
        CHECK(state.destroys==2);
        s.sample(13,true,true);
        CHECK(state.starts==2 && !state.hand && state.frames==2 && state.creates==2);
    });
    CHECK(state.destroys==3); // quarantined handle cleanup once at teardown
    scenario([](TrackingSampler& s) {
        s.sample(10,true,true);
        s.suspend(); // STOPPING
        CHECK(state.ends==1 && state.destroys==2);
        s.sample(11,true,true); // FOCUSED after READY, same activity epoch
        CHECK(state.starts==2 && state.hand && state.creates==4 && state.frames==2);
    });
    scenario([](TrackingSampler& s) {
        state.headError=XR_ERROR_TIME_INVALID;
        s.sample(10,true,true);
        CHECK(state.ends==1 && state.frames==0);
        s.sample(11,true,true);
        CHECK(state.starts==2 && !state.head && state.hand && state.frames==1 && (state.present&1)==0);
    });
    // R3-13: transient create/locate failures rearm only on successful new
    // xrBeginSession. Same focus/cycle must not retry; cap two rearms.
    scenario([](TrackingSampler& s) {
        state.failCreateAt=2;
        s.sample(10,true,true);
        CHECK(!state.hand && state.creates==2);
        s.suspend(); s.sample(11,true,true); // mere focus change
        CHECK(!state.hand && state.creates==2);
        s.suspend(); s.sessionBegan();
        s.sample(12,true,true);
        CHECK(state.hand && state.creates==4);
        state.failLocateAt=state.locates+1;
        s.sample(13,true,true);
        s.sample(14,true,true);
        CHECK(!state.hand && state.creates==4);
        s.suspend(); s.sessionBegan();
        s.sample(15,true,true);
        CHECK(state.hand && state.creates==6);
        state.failLocateAt=state.locates+1;
        s.sample(16,true,true);
        s.suspend(); s.sessionBegan();
        s.sample(17,true,true);
        CHECK(!state.hand && state.creates==6);
    });
    scenario([](TrackingSampler& s) {
        state.failCreateAt=1; state.createError=XR_ERROR_FEATURE_UNSUPPORTED;
        s.sample(10,true,true);
        CHECK(!state.hand && state.creates==1);
        s.suspend(); s.sessionBegan(); s.sample(11,true,true);
        CHECK(!state.hand && state.creates==1);
    });
    scenario([](TrackingSampler& s) {
        s.sample(10,true,true);
        state.failLocateAt=state.locates+1;
        state.failDestroyAt=1;
        s.sample(11,true,true);
        s.suspend(); s.sessionBegan(); s.sample(12,true,true);
        CHECK(!state.hand && state.creates==2 && state.destroys==2);
    });
    scenario([](TrackingSampler& s) {
        for (int i=0;i<3;++i) {
            state.headError=XR_ERROR_TIME_INVALID;
            s.sample(10+3*i,true,true);
            s.sample(11+3*i,true,true);
            CHECK(!state.head);
            state.headError=XR_SUCCESS;
            s.suspend(); s.sessionBegan();
            s.sample(12+3*i,true,true);
            CHECK(state.head==(i<2));
        }
    });
    scenario([](TrackingSampler& s) {
        state.headError=XR_ERROR_FUNCTION_UNSUPPORTED;
        s.sample(10,true,true);
        state.headError=XR_SUCCESS;
        s.suspend(); s.sessionBegan(); s.sample(11,true,true);
        CHECK(!state.head && state.hand);
    });
    // Positive session-loss result must be terminal, as must actual errors.
    for(XrResult loss:{XR_SESSION_LOSS_PENDING,XR_ERROR_SESSION_LOST,XR_ERROR_INSTANCE_LOST}) {
        scenario([&](TrackingSampler& s) {
            state.failCreateAt=2; state.createError=loss;
            bool fatal=false;
            try {s.sample(10,true,true);} catch(const std::runtime_error&) {fatal=true;}
            CHECK(fatal && state.frames==0 && state.starts==0);
        });
        CHECK(state.destroys==1);
        scenario([&](TrackingSampler& s) {
            s.sample(10,true,true);
            state.failLocateAt=3; state.locateError=loss;
            bool fatal=false;
            try {s.sample(11,true,true);} catch(const std::runtime_error&) {fatal=true;}
            CHECK(fatal && state.frames==1);
        });
        scenario([&](TrackingSampler& s) {
            s.sample(10,true,true);
            state.failDestroyAt=1; state.destroyError=loss;
            bool fatal=false;
            try {s.suspend();} catch(const std::runtime_error&) {fatal=true;}
            CHECK(fatal && state.ends==1 && state.frames==1);
        });
    }
    std::cout << "actual TrackingSampler fault injection: PASS\n";
}
