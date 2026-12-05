// Derived from the repository's S5.2 auraview.cpp (f815fb4).
#define XR_USE_PLATFORM_ANDROID
#define XR_USE_GRAPHICS_API_OPENGL_ES
#include <jni.h>
#include <EGL/egl.h>
#include <GLES3/gl3.h>
#include <openxr/openxr.h>
#include <openxr/openxr_platform.h>
#include <android/log.h>
#include "HudMailbox.h"
#include <algorithm>
#include <chrono>
#include <cstring>
#include <stdexcept>
#include <thread>
#include <vector>
#include <array>
#include <limits>
#include "TrackingPolicy.h"
#include "OptionalHands.h"
#include "HudColor.h"
#include "JointAbi.h"
#include "FrameMetrics.h"

#define LOG(...) __android_log_print(ANDROID_LOG_INFO, "AuraHudNative", __VA_ARGS__)
namespace {
hud::Mailbox mailbox;
using Clock = std::chrono::steady_clock;
void check(XrResult r, const char* operation) {
    if (XR_FAILED(r) || r == XR_SESSION_LOSS_PENDING) {
        LOG("XR_FAILURE %s code=%d", operation, r);
        throw std::runtime_error(operation);
    }
}
#define XR(x) check((x), #x)
void require(bool condition, const char* operation) {
    if (!condition) throw std::runtime_error(operation);
}
struct Run {
    std::int64_t token;
    bool release=true;
    ~Run() {
        if (release) mailbox.finish(token);
        else mailbox.cancel(token);
    }
};
struct CleanupStatus { bool confirmed=true; bool error=false; };
struct Resources {
    CleanupStatus& cleanup;
    explicit Resources(CleanupStatus& status):cleanup(status) {}
    bool eglInitialized=false;
    XrInstance instance = XR_NULL_HANDLE;
    XrSession session = XR_NULL_HANDLE;
    XrSpace view = XR_NULL_HANDLE;
    XrSwapchain swap = XR_NULL_HANDLE;
    EGLDisplay display = EGL_NO_DISPLAY;
    EGLContext context = EGL_NO_CONTEXT;
    EGLSurface surface = EGL_NO_SURFACE;
    hud::SessionCycle cycle;
    bool linearTexture=false;
    hud::Pixels linearUpload;
    ~Resources() {
        auto xrDestroyed=[&](XrResult result,const char* name) {
            if (result==XR_SUCCESS) return true;
            LOG("TEARDOWN_FAILURE %s code=%d",name,result);
            cleanup.error=true;
            return false;
        };
        auto eglDestroyed=[&](EGLBoolean result,const char* name) {
            if (result==EGL_TRUE) return;
            LOG("TEARDOWN_FAILURE %s",name);
            cleanup.error=true;
        };
        if (swap) xrDestroyed(xrDestroySwapchain(swap),"swapchain");
        if (view) xrDestroyed(xrDestroySpace(view),"VIEW");
        const bool sessionDestroyed=!session || xrDestroyed(xrDestroySession(session),"session");
        const bool instanceDestroyed=!instance || xrDestroyed(xrDestroyInstance(instance),"instance");
        cleanup.confirmed=hud::ownerTeardownConfirmed(instance!=XR_NULL_HANDLE,instanceDestroyed,
                                                      session!=XR_NULL_HANDLE,sessionDestroyed);
        // If neither session nor its parent was confirmed destroyed, the runtime
        // could still reference the graphics binding. Keep EGL and quarantine owner.
        if (!sessionDestroyed && !instanceDestroyed) {
            LOG("TEARDOWN_UNCONFIRMED_RETAIN_EGL");
            return;
        }
        if (eglInitialized) {
            eglDestroyed(eglMakeCurrent(display,EGL_NO_SURFACE,EGL_NO_SURFACE,EGL_NO_CONTEXT),"eglMakeCurrent");
            if (surface!=EGL_NO_SURFACE) eglDestroyed(eglDestroySurface(display,surface),"eglDestroySurface");
            if (context!=EGL_NO_CONTEXT) eglDestroyed(eglDestroyContext(display,context),"eglDestroyContext");
            eglDestroyed(eglTerminate(display),"eglTerminate");
        }
        eglDestroyed(eglReleaseThread(),"eglReleaseThread");
    }
};
#include "NativeTracking.h"
#include "RuntimeInventory.h"
// Upload only on content revision. The last released image can be submitted
// repeatedly until another image is acquired and released.
void upload(Resources& r, const std::vector<XrSwapchainImageOpenGLESKHR>& images,
            const hud::Pixels& pixels) {
    const hud::Pixels* uploadPixels=&pixels;
    if (r.linearTexture) {
        hud::decodeForLinearTexture(pixels,r.linearUpload);
        uploadPixels=&r.linearUpload;
    }
    XrSwapchainImageAcquireInfo ac{XR_TYPE_SWAPCHAIN_IMAGE_ACQUIRE_INFO};
    uint32_t index = 0;
    XR(xrAcquireSwapchainImage(r.swap, &ac, &index));
    XrSwapchainImageWaitInfo wait{XR_TYPE_SWAPCHAIN_IMAGE_WAIT_INFO};
    wait.timeout = 50'000'000; // Retry timeouts, never release an unwaited image.
    auto deadline = Clock::now() + std::chrono::seconds(2);
    XrResult waited;
    do {
        waited = xrWaitSwapchainImage(r.swap, &wait);
    } while (waited == XR_TIMEOUT_EXPIRED && Clock::now() < deadline);
    require(waited != XR_TIMEOUT_EXPIRED, "swapchain wait timeout");
    XR(waited);
    require(index < images.size(), "invalid swapchain image index");
    glBindTexture(GL_TEXTURE_2D, images[index].image);
    glPixelStorei(GL_UNPACK_ALIGNMENT, 4);
    glTexSubImage2D(GL_TEXTURE_2D, 0, 0, 0, hud::width, hud::height,
                    GL_RGBA, GL_UNSIGNED_BYTE, uploadPixels->data());
    GLenum error = glGetError();
    glBindTexture(GL_TEXTURE_2D, 0);
    glFlush();
    XrSwapchainImageReleaseInfo release{XR_TYPE_SWAPCHAIN_IMAGE_RELEASE_INFO};
    XR(xrReleaseSwapchainImage(r.swap, &release));
    require(error == GL_NO_ERROR, "texture upload");
}
int render(JNIEnv* env, jobject activity, std::int64_t token, jobject callbacks, CleanupStatus& cleanup) {
    Resources r(cleanup);
    if (!mailbox.active(token)) return 0;
    JavaVM* vm = nullptr;
    require(env->GetJavaVM(&vm) == JNI_OK, "GetJavaVM");
    PFN_xrInitializeLoaderKHR init = nullptr;
    XR(xrGetInstanceProcAddr(XR_NULL_HANDLE, "xrInitializeLoaderKHR",
                             reinterpret_cast<PFN_xrVoidFunction*>(&init)));
    require(init != nullptr, "loader init function");
    XrLoaderInitInfoAndroidKHR li{XR_TYPE_LOADER_INIT_INFO_ANDROID_KHR};
    li.applicationVM = vm; li.applicationContext = activity;
    XR(init(reinterpret_cast<const XrLoaderInitInfoBaseHeaderKHR*>(&li)));

    uint32_t count = 0;
    XR(xrEnumerateInstanceExtensionProperties(nullptr, 0, &count, nullptr));
    std::vector<XrExtensionProperties> props(count, {XR_TYPE_EXTENSION_PROPERTIES});
    XR(xrEnumerateInstanceExtensionProperties(nullptr, count, &count, props.data()));
    props.resize(count);
    LOG("XR_CAP EXTENSION_COUNT %u",count);
    for (const auto& p:props) LOG("XR_CAP EXT %s %u",p.extensionName,p.extensionVersion);
    auto hasExtension=[&](const char* ext) {
        return std::any_of(props.begin(),props.end(),[&](const auto& p) {
            return std::strcmp(p.extensionName,ext)==0;
        });
    };
    std::vector<const char*> extensions={XR_KHR_ANDROID_CREATE_INSTANCE_EXTENSION_NAME,
                                         XR_KHR_OPENGL_ES_ENABLE_EXTENSION_NAME};
    for (const auto* ext:extensions) require(hasExtension(ext),"required OpenXR extension");
    const bool handExtension=hasExtension(XR_EXT_HAND_TRACKING_EXTENSION_NAME);
    if (handExtension) extensions.push_back(XR_EXT_HAND_TRACKING_EXTENSION_NAME);
    for (const auto* ext:extensions) LOG("XR_CAP ENABLED %s",ext);
    XrInstanceCreateInfoAndroidKHR ai{XR_TYPE_INSTANCE_CREATE_INFO_ANDROID_KHR};
    ai.applicationVM = vm; ai.applicationActivity = activity;
    XrInstanceCreateInfo ci{XR_TYPE_INSTANCE_CREATE_INFO};
    ci.next = &ai;
    std::strcpy(ci.applicationInfo.applicationName, "AuraHUD");
    std::strcpy(ci.applicationInfo.engineName, "AuraHUD Native");
    ci.applicationInfo.apiVersion = XR_MAKE_VERSION(1,0,0); // S5.2 runtime
    ci.enabledExtensionCount = static_cast<uint32_t>(extensions.size());
    ci.enabledExtensionNames = extensions.data();
    XR(xrCreateInstance(&ci, &r.instance));
    XrSystemGetInfo si{XR_TYPE_SYSTEM_GET_INFO};
    si.formFactor = XR_FORM_FACTOR_HEAD_MOUNTED_DISPLAY;
    XrSystemId sys = XR_NULL_SYSTEM_ID;
    XR(xrGetSystem(r.instance, &si, &sys));
    XrSystemHandTrackingPropertiesEXT handProperties{XR_TYPE_SYSTEM_HAND_TRACKING_PROPERTIES_EXT};
    XrSystemProperties system{XR_TYPE_SYSTEM_PROPERTIES};
    if (handExtension) system.next=&handProperties;
    XR(xrGetSystemProperties(r.instance, sys, &system));
    LOG("XR_CAP SYSTEM vendor=%u name=%s maxLayerCount=%u maxSwapchain=%ux%u position=%u orientation=%u hands=%u",
        system.vendorId,system.systemName,system.graphicsProperties.maxLayerCount,
        system.graphicsProperties.maxSwapchainImageWidth,system.graphicsProperties.maxSwapchainImageHeight,
        system.trackingProperties.positionTracking,system.trackingProperties.orientationTracking,
        handProperties.supportsHandTracking);
    logCoreInventory(r.instance,sys);
    require(system.graphicsProperties.maxLayerCount >= 1 &&
            system.graphicsProperties.maxSwapchainImageWidth >= hud::width &&
            system.graphicsProperties.maxSwapchainImageHeight >= hud::height,
            "HUD swapchain limits");

    constexpr auto viewConfig = XR_VIEW_CONFIGURATION_TYPE_PRIMARY_STEREO;
    XR(xrEnumerateEnvironmentBlendModes(r.instance, sys, viewConfig, 0, &count, nullptr));
    std::vector<XrEnvironmentBlendMode> modes(count);
    XR(xrEnumerateEnvironmentBlendModes(r.instance, sys, viewConfig, count, &count, modes.data()));
    modes.resize(count);
    for (auto mode:modes) LOG("XR_CAP BLEND %d",static_cast<int>(mode));
    auto has = [&](XrEnvironmentBlendMode m) {
        return std::find(modes.begin(), modes.end(), m) != modes.end();
    };
    auto selected = hud::selectBlend(has(XR_ENVIRONMENT_BLEND_MODE_ADDITIVE),
                                     has(XR_ENVIRONMENT_BLEND_MODE_ALPHA_BLEND));
    require(selected != hud::Blend::Unavailable, "no transparent environment blend");
    const auto blend = selected == hud::Blend::Additive
        ? XR_ENVIRONMENT_BLEND_MODE_ADDITIVE : XR_ENVIRONMENT_BLEND_MODE_ALPHA_BLEND;
    LOG("BLEND_SELECTED %d", blend);
    PFN_xrGetOpenGLESGraphicsRequirementsKHR req = nullptr;
    XR(xrGetInstanceProcAddr(r.instance, "xrGetOpenGLESGraphicsRequirementsKHR",
                             reinterpret_cast<PFN_xrVoidFunction*>(&req)));
    require(req != nullptr, "GLES requirements function");
    XrGraphicsRequirementsOpenGLESKHR gr{XR_TYPE_GRAPHICS_REQUIREMENTS_OPENGL_ES_KHR};
    XR(req(r.instance, sys, &gr));
    EGLint major = 0, minor = 0;
    r.display = eglGetDisplay(EGL_DEFAULT_DISPLAY);
    require(r.display!=EGL_NO_DISPLAY,"eglGetDisplay");
    r.eglInitialized=eglInitialize(r.display,&major,&minor)==EGL_TRUE;
    require(r.eglInitialized,"eglInitialize");
    require(eglBindAPI(EGL_OPENGL_ES_API), "eglBindAPI");
    const EGLint config[] = {EGL_SURFACE_TYPE,EGL_PBUFFER_BIT,EGL_RENDERABLE_TYPE,EGL_OPENGL_ES3_BIT,
        EGL_RED_SIZE,8,EGL_GREEN_SIZE,8,EGL_BLUE_SIZE,8,EGL_ALPHA_SIZE,8,EGL_NONE};
    EGLConfig cfg = nullptr; EGLint configs = 0;
    require(eglChooseConfig(r.display, config, &cfg, 1, &configs) && configs > 0, "eglChooseConfig");
    const EGLint context[] = {EGL_CONTEXT_CLIENT_VERSION,3,EGL_NONE};
    r.context = eglCreateContext(r.display, cfg, EGL_NO_CONTEXT, context);
    const EGLint surface[] = {EGL_WIDTH,16,EGL_HEIGHT,16,EGL_NONE};
    r.surface = eglCreatePbufferSurface(r.display, cfg, surface);
    require(r.context != EGL_NO_CONTEXT && r.surface != EGL_NO_SURFACE &&
            eglMakeCurrent(r.display,r.surface,r.surface,r.context), "eglMakeCurrent");
    GLint glMajor = 0, glMinor = 0;
    glGetIntegerv(GL_MAJOR_VERSION, &glMajor); glGetIntegerv(GL_MINOR_VERSION, &glMinor);
    auto glVersion = XR_MAKE_VERSION(glMajor,glMinor,0);
    require(glVersion >= gr.minApiVersionSupported && glVersion <= gr.maxApiVersionSupported,
            "GLES version outside runtime requirements");
    if (!mailbox.active(token)) return 0;
    XrGraphicsBindingOpenGLESAndroidKHR gb{XR_TYPE_GRAPHICS_BINDING_OPENGL_ES_ANDROID_KHR};
    gb.display = r.display; gb.config = cfg; gb.context = r.context;
    XrSessionCreateInfo sc{XR_TYPE_SESSION_CREATE_INFO};
    sc.next = &gb; sc.systemId = sys;
    XR(xrCreateSession(r.instance, &sc, &r.session));
    XrReferenceSpaceCreateInfo ref{XR_TYPE_REFERENCE_SPACE_CREATE_INFO};
    ref.referenceSpaceType = XR_REFERENCE_SPACE_TYPE_VIEW;
    ref.poseInReferenceSpace.orientation.w = 1;
    XR(xrCreateReferenceSpace(r.session, &ref, &r.view));
    // Declared after Resources: LOCAL and hand trackers die before XR session/EGL.
    TrackingSampler tracking(env,callbacks);
    // Revoke before tracking and XR resource destructors (which may block).
    struct PresentationGuard {
        std::int64_t token;
        ~PresentationGuard() { mailbox.invalidatePresentation(token); }
    } presentationGuard{token};
    tracking.initialize(r.instance,r.session,r.view,handExtension,handProperties.supportsHandTracking==XR_TRUE);

    XR(xrEnumerateSwapchainFormats(r.session,0,&count,nullptr));
    std::vector<int64_t> formats(count);
    XR(xrEnumerateSwapchainFormats(r.session,count,&count,formats.data()));
    formats.resize(count);
    for (auto f:formats) LOG("XR_CAP FORMAT 0x%llx",static_cast<unsigned long long>(f));
    int64_t format = 0;
    for (auto f : {GL_SRGB8_ALPHA8, GL_RGBA8}) {
        if (std::find(formats.begin(),formats.end(),f) != formats.end()) { format=f; break; }
    }
    require(format != 0, "no RGBA swapchain format");
    r.linearTexture=format==GL_RGBA8;
    LOG("XR_CAP FORMAT_SELECTED 0x%llx linear_decode=%d",static_cast<unsigned long long>(format),r.linearTexture);
    XrSwapchainCreateInfo sw{XR_TYPE_SWAPCHAIN_CREATE_INFO};
    sw.usageFlags = XR_SWAPCHAIN_USAGE_COLOR_ATTACHMENT_BIT |
                    XR_SWAPCHAIN_USAGE_SAMPLED_BIT | XR_SWAPCHAIN_USAGE_TRANSFER_DST_BIT;
    sw.format=format; sw.sampleCount=1; sw.width=hud::width; sw.height=hud::height;
    sw.faceCount=1; sw.arraySize=1; sw.mipCount=1;
    XR(xrCreateSwapchain(r.session,&sw,&r.swap));
    XR(xrEnumerateSwapchainImages(r.swap,0,&count,nullptr));
    require(count > 0, "no swapchain images");
    std::vector<XrSwapchainImageOpenGLESKHR> images(count,{XR_TYPE_SWAPCHAIN_IMAGE_OPENGL_ES_KHR});
    XR(xrEnumerateSwapchainImages(r.swap,count,&count,
                                 reinterpret_cast<XrSwapchainImageBaseHeader*>(images.data())));
    images.resize(count);
    LOG("XR_CAP SWAPCHAIN images=%u width=%d height=%d",count,hud::width,hud::height);
    XrCompositionLayerQuad quad{XR_TYPE_COMPOSITION_LAYER_QUAD};
    quad.layerFlags = XR_COMPOSITION_LAYER_BLEND_TEXTURE_SOURCE_ALPHA_BIT;
    quad.space=r.view; quad.eyeVisibility=XR_EYE_VISIBILITY_BOTH;
    quad.subImage.swapchain=r.swap;
    quad.subImage.imageRect.extent={hud::width,hud::height};
    quad.pose.orientation.w=1;
    hud::UploadedRevision uploaded;
    std::uint64_t frames=0, layers=0, uploads=0;
    bool exitSent=false, focused=false, visible=false, runtimeLost=false, approvalFocusKnown=false;
    hud::FrameMetrics metrics;
    auto elapsedNs=[](Clock::time_point from) {
        return static_cast<std::uint64_t>(std::chrono::duration_cast<std::chrono::nanoseconds>(
            Clock::now()-from).count());
    };
    auto report=[&]() {
        if (!metrics.frames) return;
        using U=unsigned long long;
        LOG("XR_PERF frames=%llu layers=%llu skipped=%llu focused=%llu uploads=%llu period_us=%llu wait_us=%llu begin_us=%llu track_us=%llu track_max_us=%llu upload_us=%llu upload_max_us=%llu end_us=%llu end_max_us=%llu",
            U(metrics.frames),U(metrics.rendered),U(metrics.skipped),U(metrics.focused),U(metrics.uploads),
            U(metrics.period.meanUs()),U(metrics.wait.meanUs()),U(metrics.begin.meanUs()),
            U(metrics.tracking.meanUs()),U(metrics.tracking.maxUs()),U(metrics.upload.meanUs()),
            U(metrics.upload.maxUs()),U(metrics.end.meanUs()),U(metrics.end.maxUs()));
        metrics={};
    };
    auto started=Clock::now(), exitDeadline=started;
    LOG("SESSION_READY_FOR_EVENTS");
    while (true) {
        XrEventDataBuffer event{XR_TYPE_EVENT_DATA_BUFFER};
        XrResult result;
        bool done=false;
        while ((result=xrPollEvent(r.instance,&event)) == XR_SUCCESS) {
            if (event.type == XR_TYPE_EVENT_DATA_SESSION_STATE_CHANGED) {
                auto* change = reinterpret_cast<XrEventDataSessionStateChanged*>(&event);
                if (change->session == r.session) {
                    LOG("STATE %d", change->state);
                    const bool nowFocused=change->state==XR_SESSION_STATE_FOCUSED;
                    approvalFocusKnown=nowFocused;
                    if (!nowFocused) mailbox.invalidatePresentation(token);
                    auto lifecycle=hud::SessionEvent::Other;
                    switch (change->state) {
                    case XR_SESSION_STATE_READY: lifecycle=hud::SessionEvent::Ready; break;
                    case XR_SESSION_STATE_STOPPING: lifecycle=hud::SessionEvent::Stopping; break;
                    case XR_SESSION_STATE_EXITING: lifecycle=hud::SessionEvent::Exiting; break;
                    case XR_SESSION_STATE_LOSS_PENDING: lifecycle=hud::SessionEvent::Loss; break;
                    default: break;
                    }
                    // Terminal events only retire the generation here; teardown
                    // attempts child destruction without masking the real loss.
                    if (focused && !nowFocused &&
                        (lifecycle==hud::SessionEvent::Other || lifecycle==hud::SessionEvent::Ready))
                        tracking.suspend();
                    focused=nowFocused;
                    visible=nowFocused || change->state==XR_SESSION_STATE_VISIBLE;
                    auto disposition=r.cycle.event(lifecycle,mailbox.active(token),exitSent,[&] {
                        XrSessionBeginInfo begin{XR_TYPE_SESSION_BEGIN_INFO};
                        begin.primaryViewConfigurationType=viewConfig;
                        XR(xrBeginSession(r.session,&begin));
                        uploaded={};
                        tracking.sessionBegan();
                    },[&] { XR(xrEndSession(r.session)); },
                    [&] { tracking.suspend(); },[&] { tracking.end(); });
                    if (disposition!=hud::SessionDisposition::Continue) {
                        runtimeLost=disposition==hud::SessionDisposition::RuntimeLoss;
                        done=true; break;
                    }
                    // Runtime-driven STOPPING leaves the same session/owner
                    // polling IDLE -> READY; no recreate or repeat begin.
                }
            } else if (event.type==XR_TYPE_EVENT_DATA_REFERENCE_SPACE_CHANGE_PENDING) {
                const auto* change=reinterpret_cast<const XrEventDataReferenceSpaceChangePending*>(&event);
                if (change->session==r.session && change->referenceSpaceType==XR_REFERENCE_SPACE_TYPE_LOCAL)
                    tracking.referenceChange(change->changeTime);
            } else if (event.type==XR_TYPE_EVENT_DATA_EVENTS_LOST) {
                mailbox.invalidatePresentation(token);
                approvalFocusKnown=false; // wait for an explicit FOCUSED event
                // The runtime may have dropped a LOCAL change. Invalidate all prior neutral data.
                tracking.suspend();
            } else if (event.type == XR_TYPE_EVENT_DATA_INSTANCE_LOSS_PENDING) {
                mailbox.invalidatePresentation(token);
                runtimeLost=true; done=true; break;
            }
            event={XR_TYPE_EVENT_DATA_BUFFER};
        }
        if (done) break;
        XR(result);
        auto now=Clock::now();
        if (!mailbox.active(token)) {
            tracking.suspend();
            if (!r.cycle.running()) break;
            if (!exitSent) {
                XR(xrRequestExitSession(r.session));
                exitSent=true; exitDeadline=now+std::chrono::seconds(5);
                LOG("EXIT_REQUESTED");
            }
            if (now >= exitDeadline) throw std::runtime_error("STOPPING timeout");
        }
        if (!r.cycle.running()) {
            mailbox.invalidatePresentation(token);
            if (r.cycle.awaitingInitialReady() && now-started > std::chrono::seconds(45))
                throw std::runtime_error("READY timeout");
            std::this_thread::sleep_for(std::chrono::milliseconds(r.cycle.awaitingInitialReady()?10:50)); continue;
        }
        XrFrameWaitInfo wi{XR_TYPE_FRAME_WAIT_INFO};
        XrFrameState fs{XR_TYPE_FRAME_STATE};
        auto phase=Clock::now();
        const auto waitResult=xrWaitFrame(r.session,&wi,&fs);
        if (waitResult!=XR_SUCCESS || !fs.shouldRender || !approvalFocusKnown || exitSent)
            mailbox.invalidatePresentation(token);
        check(waitResult,"xrWaitFrame");
        metrics.wait.add(elapsedNs(phase));
        XrFrameBeginInfo fi{XR_TYPE_FRAME_BEGIN_INFO};
        phase=Clock::now();
        const auto beginResult=xrBeginFrame(r.session,&fi);
        if (beginResult!=XR_SUCCESS) mailbox.invalidatePresentation(token);
        check(beginResult,"xrBeginFrame");
        metrics.begin.add(elapsedNs(phase));
        ++frames;
        bool draw=false;
        bool failed=false;
        const bool allowed=hud::maySubmit(fs.shouldRender,visible,exitSent);
        try {
            // Tracking is independent of HUD visibility; hidden still permits B's intentional
            // reveal gesture while focused. Layer itself remains in VIEW.
            phase=Clock::now();
            tracking.sample(fs.predictedDisplayTime,focused,!exitSent && mailbox.active(token));
            metrics.tracking.add(elapsedNs(phase));
            if (allowed) {
                auto state=mailbox.read(token);
                if (hud::needsUpload(state,uploaded.revision)) {
                    phase=Clock::now();
                    upload(r,images,*state.pixels);
                    metrics.upload.add(elapsedNs(phase));
                    ++metrics.uploads;
                    uploaded.record(state); ++uploads;
                }
                // Re-read even on a no-upload frame. Newer visible content can
                // wait a frame, but hide/cancel (including hide->show) cannot.
                state=mailbox.read(token);
                draw=uploaded.draw(true,state);
                quad.pose.position={0,state.y,-1.f};
                quad.size={.40f*state.scale,.20f*state.scale};
            }
        } catch (const std::exception& e) {
            LOG("FRAME_FAILURE %s",e.what());
            failed=true;
        }
        if (draw) draw=uploaded.draw(true,mailbox.read(token));
        const XrCompositionLayerBaseHeader* layer=
            reinterpret_cast<const XrCompositionLayerBaseHeader*>(&quad);
        XrFrameEndInfo end{XR_TYPE_FRAME_END_INFO};
        end.displayTime=fs.predictedDisplayTime;
        end.environmentBlendMode=blend;
        end.layerCount=draw?1:0;
        end.layers=draw?&layer:nullptr;
        phase=Clock::now();
        const bool approvalFrame=draw && !failed && focused && approvalFocusKnown && !exitSent &&
                                 waitResult==XR_SUCCESS && beginResult==XR_SUCCESS;
        const auto endResult=hud::finishPresentedFrame(mailbox,token,uploaded,approvalFrame,
            [&] { return xrEndFrame(r.session,&end); },XR_SUCCESS);
        check(endResult,"xrEndFrame");
        metrics.end.add(elapsedNs(phase));
        metrics.finish(draw,allowed,focused,fs.predictedDisplayPeriod);
        if (metrics.reportDue()) report();
        if (draw) ++layers;
        if (failed) throw std::runtime_error("frame upload failed");
    }
    report();
    LOG("END frames=%llu layers=%llu uploads=%llu",
        static_cast<unsigned long long>(frames),static_cast<unsigned long long>(layers),
        static_cast<unsigned long long>(uploads));
    tracking.end();
    return runtimeLost?2:0;
}
} // namespace

extern "C" JNIEXPORT jlong JNICALL
Java_io_github_superl3_aurahud_renderer_NativeBridge_begin(JNIEnv*, jobject) {
    return mailbox.begin();
}
extern "C" JNIEXPORT jboolean JNICALL
Java_io_github_superl3_aurahud_renderer_NativeBridge_active(JNIEnv*, jobject, jlong token) {
    return mailbox.active(token);
}
extern "C" JNIEXPORT jboolean JNICALL
Java_io_github_superl3_aurahud_renderer_NativeBridge_owns(JNIEnv*, jobject, jlong token) {
    return mailbox.owns(token);
}
extern "C" JNIEXPORT void JNICALL
Java_io_github_superl3_aurahud_renderer_NativeBridge_cancel(JNIEnv*, jobject, jlong token) {
    mailbox.cancel(token);
}
extern "C" JNIEXPORT void JNICALL
Java_io_github_superl3_aurahud_renderer_NativeBridge_abandon(JNIEnv*, jobject, jlong token) {
    // Only for thread-start failure before run() is entered.
    if (mailbox.enter(token)) mailbox.finish(token);
}
namespace {
jboolean publishPixels(JNIEnv* env,jlong token,jbyteArray rgba,jlong preview) {
    try {
        if (!rgba) return mailbox.publish(token,nullptr,preview);
        if (env->GetArrayLength(rgba) != static_cast<jsize>(hud::byteCount)) return JNI_FALSE;
        auto data=mailbox.acquireWritable(token);
        if (!data) return JNI_FALSE;
        env->GetByteArrayRegion(rgba,0,static_cast<jsize>(data->size()),
                                reinterpret_cast<jbyte*>(data->data()));
        if (env->ExceptionCheck()) return JNI_FALSE;
        return mailbox.publish(token,std::move(data),preview);
    } catch (...) { return JNI_FALSE; }
}
}
extern "C" JNIEXPORT jboolean JNICALL
Java_io_github_superl3_aurahud_renderer_NativeBridge_publish(JNIEnv* env, jobject, jlong token, jbyteArray rgba) {
    return publishPixels(env,token,rgba,0);
}
extern "C" JNIEXPORT jboolean JNICALL
Java_io_github_superl3_aurahud_renderer_NativeBridge_requestPreview(JNIEnv*, jobject, jlong token,jlong preview) {
    return mailbox.requestPreview(token,preview);
}
extern "C" JNIEXPORT jboolean JNICALL
Java_io_github_superl3_aurahud_renderer_NativeBridge_publishPreview(JNIEnv* env,jobject,jlong token,jbyteArray rgba,jlong preview) {
    return publishPixels(env,token,rgba,preview);
}
extern "C" JNIEXPORT jlong JNICALL
Java_io_github_superl3_aurahud_renderer_NativeBridge_presentationReceipt(JNIEnv*,jobject,jlong token,jlong preview) {
    return mailbox.presentationReceipt(token,preview);
}
extern "C" JNIEXPORT jboolean JNICALL
Java_io_github_superl3_aurahud_renderer_NativeBridge_place(JNIEnv*, jobject, jlong token, jfloat y, jfloat scale) {
    return mailbox.place(token,y,scale);
}
extern "C" JNIEXPORT jint JNICALL
Java_io_github_superl3_aurahud_renderer_NativeBridge_run(JNIEnv* env, jobject, jobject activity, jlong token, jobject callbacks) {
    if (!mailbox.enter(token)) return 1;
    Run guard{token};
    CleanupStatus cleanup;
    int result=0;
    try { result=render(env,activity,token,callbacks,cleanup); }
    catch (const std::exception& e) { LOG("ABORT %s",e.what()); result=2; }
    catch (...) { LOG("ABORT unknown"); result=3; }
    if (!cleanup.confirmed) {
        guard.release=false;
        LOG("TEARDOWN_UNCONFIRMED");
        return 4; // Kotlin retains process lease; no native/managed re-entry.
    }
    return cleanup.error?2:result;
}
