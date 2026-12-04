#define XR_USE_PLATFORM_ANDROID
#define XR_USE_GRAPHICS_API_OPENGL_ES
#include <jni.h>
#include <EGL/egl.h>
#include <GLES3/gl3.h>
#include <openxr/openxr.h>
#include <openxr/openxr_platform.h>
#include <android/log.h>
#include "RunGate.h"
#include <vector>
#include <algorithm>
#include <cstring>
#include <chrono>
#include <thread>
#include <stdexcept>
#define LOG(...) __android_log_print(ANDROID_LOG_INFO,"AuraView",__VA_ARGS__)
static RunGate runGate;
static void check(XrResult r,const char* name){if(XR_FAILED(r)){LOG("FAIL %s result=%d",name,r);throw std::runtime_error(name);}}
#define XR(x) check((x),#x)
struct Resources {
 XrInstance i=XR_NULL_HANDLE;XrSession s=XR_NULL_HANDLE;XrSpace view=XR_NULL_HANDLE;XrSwapchain swap=XR_NULL_HANDLE;
 EGLDisplay display=EGL_NO_DISPLAY;EGLContext context=EGL_NO_CONTEXT;EGLSurface surface=EGL_NO_SURFACE;bool running=false;
 ~Resources(){if(swap)xrDestroySwapchain(swap);if(view)xrDestroySpace(view);if(s)xrDestroySession(s);if(i)xrDestroyInstance(i);if(display!=EGL_NO_DISPLAY){eglMakeCurrent(display,EGL_NO_SURFACE,EGL_NO_SURFACE,EGL_NO_CONTEXT);if(surface!=EGL_NO_SURFACE)eglDestroySurface(display,surface);if(context!=EGL_NO_CONTEXT)eglDestroyContext(display,context);eglTerminate(display);}}
};
extern "C" JNIEXPORT jlong JNICALL Java_com_aurahud_stockview_MainActivity_beginRun(JNIEnv*,jobject){return runGate.begin();}
extern "C" JNIEXPORT void JNICALL Java_com_aurahud_stockview_MainActivity_requestStop(JNIEnv*,jobject,jlong token){runGate.cancel(token);}
extern "C" JNIEXPORT void JNICALL Java_com_aurahud_stockview_MainActivity_runView(JNIEnv* env,jobject activity,jlong token,jbyteArray pixels,jint w,jint h){
 Resources r;try{
 auto stopped=[&](){return !runGate.active(token);};LOG("RUN_BEGIN token=%lld",(long long)token);if(stopped())return;
 JavaVM* vm=nullptr;env->GetJavaVM(&vm);
 PFN_xrInitializeLoaderKHR init=nullptr;XR(xrGetInstanceProcAddr(XR_NULL_HANDLE,"xrInitializeLoaderKHR",reinterpret_cast<PFN_xrVoidFunction*>(&init)));XrLoaderInitInfoAndroidKHR li{XR_TYPE_LOADER_INIT_INFO_ANDROID_KHR};li.applicationVM=vm;li.applicationContext=activity;XR(init(reinterpret_cast<const XrLoaderInitInfoBaseHeaderKHR*>(&li)));LOG("LOADER_INIT OK");
 uint32_t ec=0;XR(xrEnumerateInstanceExtensionProperties(nullptr,0,&ec,nullptr));std::vector<XrExtensionProperties> ep(ec,{XR_TYPE_EXTENSION_PROPERTIES});XR(xrEnumerateInstanceExtensionProperties(nullptr,ec,&ec,ep.data()));auto has=[&](const char* n){return std::any_of(ep.begin(),ep.end(),[&](auto& e){return strcmp(e.extensionName,n)==0;});};
 std::vector<const char*> ex={XR_KHR_ANDROID_CREATE_INSTANCE_EXTENSION_NAME,XR_KHR_OPENGL_ES_ENABLE_EXTENSION_NAME};for(auto n:ex)if(!has(n)){LOG("EXTENSION_MISSING %s",n);return;}
 XrInstanceCreateInfoAndroidKHR ai{XR_TYPE_INSTANCE_CREATE_INFO_ANDROID_KHR};ai.applicationVM=vm;ai.applicationActivity=activity;XrInstanceCreateInfo ci{XR_TYPE_INSTANCE_CREATE_INFO};ci.next=&ai;strcpy(ci.applicationInfo.applicationName,"AuraHUD VIEW probe");strcpy(ci.applicationInfo.engineName,"Native test");ci.applicationInfo.apiVersion=XR_MAKE_VERSION(1,0,0);ci.enabledExtensionCount=ex.size();ci.enabledExtensionNames=ex.data();XR(xrCreateInstance(&ci,&r.i));XrInstanceProperties ip{XR_TYPE_INSTANCE_PROPERTIES};XR(xrGetInstanceProperties(r.i,&ip));LOG("INSTANCE OK runtime=%s version=%u.%u.%u",ip.runtimeName,XR_VERSION_MAJOR(ip.runtimeVersion),XR_VERSION_MINOR(ip.runtimeVersion),XR_VERSION_PATCH(ip.runtimeVersion));
 XrSystemGetInfo si{XR_TYPE_SYSTEM_GET_INFO};si.formFactor=XR_FORM_FACTOR_HEAD_MOUNTED_DISPLAY;XrSystemId sys;XR(xrGetSystem(r.i,&si,&sys));
 uint32_t bc=0;XR(xrEnumerateEnvironmentBlendModes(r.i,sys,XR_VIEW_CONFIGURATION_TYPE_PRIMARY_STEREO,0,&bc,nullptr));std::vector<XrEnvironmentBlendMode> modes(bc);XR(xrEnumerateEnvironmentBlendModes(r.i,sys,XR_VIEW_CONFIGURATION_TYPE_PRIMARY_STEREO,bc,&bc,modes.data()));XrEnvironmentBlendMode blend=XR_ENVIRONMENT_BLEND_MODE_OPAQUE;for(auto b:modes)LOG("BLEND_SUPPORTED %d",b);if(std::find(modes.begin(),modes.end(),XR_ENVIRONMENT_BLEND_MODE_ADDITIVE)!=modes.end())blend=XR_ENVIRONMENT_BLEND_MODE_ADDITIVE;else if(std::find(modes.begin(),modes.end(),XR_ENVIRONMENT_BLEND_MODE_ALPHA_BLEND)!=modes.end())blend=XR_ENVIRONMENT_BLEND_MODE_ALPHA_BLEND;else {LOG("NO_TRANSPARENT_BLEND abort");return;}LOG("BLEND_SELECTED %d",blend);
 PFN_xrGetOpenGLESGraphicsRequirementsKHR req=nullptr;XR(xrGetInstanceProcAddr(r.i,"xrGetOpenGLESGraphicsRequirementsKHR",reinterpret_cast<PFN_xrVoidFunction*>(&req)));XrGraphicsRequirementsOpenGLESKHR gr{XR_TYPE_GRAPHICS_REQUIREMENTS_OPENGL_ES_KHR};XR(req(r.i,sys,&gr));
 r.display=eglGetDisplay(EGL_DEFAULT_DISPLAY);EGLint major,minor;if(r.display==EGL_NO_DISPLAY||!eglInitialize(r.display,&major,&minor))throw std::runtime_error("eglInitialize");eglBindAPI(EGL_OPENGL_ES_API);EGLint ca[]={EGL_SURFACE_TYPE,EGL_PBUFFER_BIT,EGL_RENDERABLE_TYPE,EGL_OPENGL_ES3_BIT,EGL_RED_SIZE,8,EGL_GREEN_SIZE,8,EGL_BLUE_SIZE,8,EGL_ALPHA_SIZE,8,EGL_NONE};EGLConfig cfg;EGLint n=0;if(!eglChooseConfig(r.display,ca,&cfg,1,&n)||!n)throw std::runtime_error("eglChooseConfig");EGLint cx[]={EGL_CONTEXT_CLIENT_VERSION,3,EGL_NONE};r.context=eglCreateContext(r.display,cfg,EGL_NO_CONTEXT,cx);EGLint pa[]={EGL_WIDTH,16,EGL_HEIGHT,16,EGL_NONE};r.surface=eglCreatePbufferSurface(r.display,cfg,pa);if(r.context==EGL_NO_CONTEXT||r.surface==EGL_NO_SURFACE||!eglMakeCurrent(r.display,r.surface,r.surface,r.context))throw std::runtime_error("eglMakeCurrent");
 XrGraphicsBindingOpenGLESAndroidKHR gb{XR_TYPE_GRAPHICS_BINDING_OPENGL_ES_ANDROID_KHR};gb.display=r.display;gb.config=cfg;gb.context=r.context;XrSessionCreateInfo sc{XR_TYPE_SESSION_CREATE_INFO};sc.next=&gb;sc.systemId=sys;XR(xrCreateSession(r.i,&sc,&r.s));LOG("SESSION OK");
 XrReferenceSpaceCreateInfo ref{XR_TYPE_REFERENCE_SPACE_CREATE_INFO};ref.referenceSpaceType=XR_REFERENCE_SPACE_TYPE_VIEW;ref.poseInReferenceSpace.orientation.w=1;XR(xrCreateReferenceSpace(r.s,&ref,&r.view));LOG("VIEW_SPACE OK");
 uint32_t fc=0;XR(xrEnumerateSwapchainFormats(r.s,0,&fc,nullptr));std::vector<int64_t> formats(fc);XR(xrEnumerateSwapchainFormats(r.s,fc,&fc,formats.data()));int64_t fmt=0;for(auto f:{GL_RGBA8,GL_SRGB8_ALPHA8})if(std::find(formats.begin(),formats.end(),f)!=formats.end()){fmt=f;break;}if(!fmt){LOG("NO_RGBA_FORMAT");return;}
 XrSwapchainCreateInfo sw{XR_TYPE_SWAPCHAIN_CREATE_INFO};sw.usageFlags=XR_SWAPCHAIN_USAGE_COLOR_ATTACHMENT_BIT|XR_SWAPCHAIN_USAGE_SAMPLED_BIT|XR_SWAPCHAIN_USAGE_TRANSFER_DST_BIT;sw.format=fmt;sw.sampleCount=1;sw.width=w;sw.height=h;sw.faceCount=1;sw.arraySize=1;sw.mipCount=1;XR(xrCreateSwapchain(r.s,&sw,&r.swap));LOG("SWAPCHAIN OK");uint32_t ic=0;XR(xrEnumerateSwapchainImages(r.swap,0,&ic,nullptr));std::vector<XrSwapchainImageOpenGLESKHR> imgs(ic,{XR_TYPE_SWAPCHAIN_IMAGE_OPENGL_ES_KHR});XR(xrEnumerateSwapchainImages(r.swap,ic,&ic,reinterpret_cast<XrSwapchainImageBaseHeader*>(imgs.data())));
 std::vector<unsigned char> data(w*h*4);env->GetByteArrayRegion(pixels,0,data.size(),reinterpret_cast<jbyte*>(data.data()));for(int y=0;y<h/2;y++)for(int x=0;x<w*4;x++)std::swap(data[y*w*4+x],data[(h-1-y)*w*4+x]);
 XrCompositionLayerQuad quad{XR_TYPE_COMPOSITION_LAYER_QUAD};quad.layerFlags=XR_COMPOSITION_LAYER_BLEND_TEXTURE_SOURCE_ALPHA_BIT;quad.space=r.view;quad.eyeVisibility=XR_EYE_VISIBILITY_BOTH;quad.subImage.swapchain=r.swap;quad.subImage.imageRect.extent={w,h};quad.pose.orientation.w=1;quad.pose.position={0,0.10f,-1};quad.size={0.34f,0.085f};
 auto start=std::chrono::steady_clock::now();auto shown=start;bool shownOnce=false,uploaded=false,hiddenLogged=false,exitSent=false;long frames=0,visible=0;
 while(true){
 XrEventDataBuffer event{XR_TYPE_EVENT_DATA_BUFFER};XrResult er;while((er=xrPollEvent(r.i,&event))==XR_SUCCESS){if(event.type==XR_TYPE_EVENT_DATA_SESSION_STATE_CHANGED){auto* st=reinterpret_cast<XrEventDataSessionStateChanged*>(&event);auto state=st->state;LOG("STATE %d",state);if(state==XR_SESSION_STATE_READY){XrSessionBeginInfo bi{XR_TYPE_SESSION_BEGIN_INFO};bi.primaryViewConfigurationType=XR_VIEW_CONFIGURATION_TYPE_PRIMARY_STEREO;XR(xrBeginSession(r.s,&bi));r.running=true;}if(state==XR_SESSION_STATE_STOPPING){XR(xrEndSession(r.s));r.running=false;LOG("END frames=%ld visible=%ld",frames,visible);return;}if(state==XR_SESSION_STATE_EXITING||state==XR_SESSION_STATE_LOSS_PENDING){LOG("END frames=%ld visible=%ld",frames,visible);return;}}else if(event.type==XR_TYPE_EVENT_DATA_INSTANCE_LOSS_PENDING)return;event={XR_TYPE_EVENT_DATA_BUFFER};}if(XR_FAILED(er))check(er,"xrPollEvent");
 auto now=std::chrono::steady_clock::now();auto seconds=std::chrono::duration_cast<std::chrono::seconds>(now-shown).count();if(stopped()||(!shownOnce&&now-start>std::chrono::seconds(30))||(shownOnce&&seconds>=40)){if(!r.running)break;if(!exitSent){XrResult rr=xrRequestExitSession(r.s);LOG("REQUEST_EXIT %d reason=%s",rr,stopped()?"cancelled":(!shownOnce?"no_visible_frame":"test_complete"));exitSent=true;if(XR_FAILED(rr))break;}if(now-start>std::chrono::seconds(75))break;}if(!r.running){std::this_thread::sleep_for(std::chrono::milliseconds(10));continue;}
 XrFrameWaitInfo wi{XR_TYPE_FRAME_WAIT_INFO};XrFrameState fs{XR_TYPE_FRAME_STATE};XR(xrWaitFrame(r.s,&wi,&fs));XrFrameBeginInfo fi{XR_TYPE_FRAME_BEGIN_INFO};XR(xrBeginFrame(r.s,&fi));frames++;bool draw=fs.shouldRender&&(!shownOnce||seconds<30)&&!stopped()&&!exitSent;
 if(draw&&!uploaded){XrSwapchainImageAcquireInfo ac{XR_TYPE_SWAPCHAIN_IMAGE_ACQUIRE_INFO};uint32_t idx;XR(xrAcquireSwapchainImage(r.swap,&ac,&idx));XrSwapchainImageWaitInfo wt{XR_TYPE_SWAPCHAIN_IMAGE_WAIT_INFO};wt.timeout=XR_INFINITE_DURATION;XR(xrWaitSwapchainImage(r.swap,&wt));glBindTexture(GL_TEXTURE_2D,imgs[idx].image);glTexSubImage2D(GL_TEXTURE_2D,0,0,0,w,h,GL_RGBA,GL_UNSIGNED_BYTE,data.data());GLenum err=glGetError();glBindTexture(GL_TEXTURE_2D,0);glFlush();XrSwapchainImageReleaseInfo ri{XR_TYPE_SWAPCHAIN_IMAGE_RELEASE_INFO};XR(xrReleaseSwapchainImage(r.swap,&ri));if(err){LOG("GL_UPLOAD_ERROR %u",err);draw=false;}else{uploaded=true;LOG("TEXTURE_UPLOAD OK");}}
 if(shownOnce&&seconds>=30&&!hiddenLogged){hiddenLogged=true;LOG("HUD_HIDDEN");}const XrCompositionLayerBaseHeader* layer=reinterpret_cast<const XrCompositionLayerBaseHeader*>(&quad);XrFrameEndInfo end{XR_TYPE_FRAME_END_INFO};end.displayTime=fs.predictedDisplayTime;end.environmentBlendMode=blend;end.layerCount=draw&&uploaded?1:0;end.layers=end.layerCount?&layer:nullptr;XR(xrEndFrame(r.s,&end));if(end.layerCount){if(!shownOnce){shownOnce=true;shown=std::chrono::steady_clock::now();LOG("TEST_BEGIN VIEW relative quad");}visible++;if(visible==1||visible%300==0)LOG("VIEW_LAYER_SUBMITTED count=%ld",visible);}
 }LOG("END frames=%ld visible=%ld",frames,visible);
 }catch(const std::exception& e){LOG("ABORT %s",e.what());}
}

