#define XR_USE_PLATFORM_ANDROID
#define XR_USE_GRAPHICS_API_OPENGL_ES
#include <jni.h>
#include <EGL/egl.h>
#include <openxr/openxr.h>
#include <openxr/openxr_platform.h>
#include <cmath>
#include <cstdio>
#include <unistd.h>

struct Context {
    XrInstance instance{};
    XrSession session{};
    XrSpace space{};
    XrSwapchain chain{};
    EGLDisplay d{};
    EGLContext gl{};
    EGLSurface surface{};
    ~Context(){
        if(chain)xrDestroySwapchain(chain);
        if(space)xrDestroySpace(space);
        if(session)xrDestroySession(session);
        if(instance)xrDestroyInstance(instance);
        if(d){
            eglMakeCurrent(d,EGL_NO_SURFACE,EGL_NO_SURFACE,EGL_NO_CONTEXT);
            if(surface)eglDestroySurface(d,surface);
            if(gl)eglDestroyContext(d,gl);
            eglReleaseThread();
        }
    }
};
#define CK(call) do{XrResult result=(call);if(XR_FAILED(result)){char err[256];snprintf(err,sizeof(err),"%s : %d",#call,int(result));return env->NewStringUTF(err);}}while(0)
#define EXT(name) PFN_##name name=nullptr; CK(xrGetInstanceProcAddr(c.instance,#name,(PFN_xrVoidFunction*)&name))
extern "C" JNIEXPORT jstring JNICALL Java_local_aura_flat_Head_runXR(JNIEnv* env,jobject obj,jint w,jint h,jint angle){
    Context c;
    JavaVM* vm;env->GetJavaVM(&vm);
    auto cls=env->GetObjectClass(obj);
    auto done=env->GetMethodID(cls,"done","()Z");
    auto ready=env->GetMethodID(cls,"ready","(Landroid/view/Surface;)V");
    EXT(xrInitializeLoaderKHR);
    XrLoaderInitInfoAndroidKHR loader{XR_TYPE_LOADER_INIT_INFO_ANDROID_KHR};
    loader.applicationVM=vm;loader.applicationContext=obj;
    CK(xrInitializeLoaderKHR((XrLoaderInitInfoBaseHeaderKHR*)&loader));
    XrInstanceCreateInfoAndroidKHR android{XR_TYPE_INSTANCE_CREATE_INFO_ANDROID_KHR};
    android.applicationVM=vm;android.applicationActivity=obj;
    const char* extensions[]={"XR_KHR_android_create_instance","XR_KHR_opengl_es_enable","XR_KHR_android_surface_swapchain"};
    XrInstanceCreateInfo info{XR_TYPE_INSTANCE_CREATE_INFO,&android};
    snprintf(info.applicationInfo.applicationName,128,"AuraFlat");info.applicationInfo.apiVersion=XR_MAKE_VERSION(1,0,0);
    info.enabledExtensionCount=3;info.enabledExtensionNames=extensions;
    CK(xrCreateInstance(&info,&c.instance));
    XrSystemGetInfo sys{XR_TYPE_SYSTEM_GET_INFO,nullptr,XR_FORM_FACTOR_HEAD_MOUNTED_DISPLAY};
    XrSystemId id;CK(xrGetSystem(c.instance,&sys,&id));
    EXT(xrGetOpenGLESGraphicsRequirementsKHR);
    XrGraphicsRequirementsOpenGLESKHR req{XR_TYPE_GRAPHICS_REQUIREMENTS_OPENGL_ES_KHR};
    CK(xrGetOpenGLESGraphicsRequirementsKHR(c.instance,id,&req));
    c.d=eglGetDisplay(EGL_DEFAULT_DISPLAY);
    EGLint attrs[]={EGL_SURFACE_TYPE,EGL_PBUFFER_BIT,EGL_RENDERABLE_TYPE,EGL_OPENGL_ES3_BIT,EGL_NONE};
    EGLConfig config; EGLint count;
    if(!eglInitialize(c.d,nullptr,nullptr)||!eglChooseConfig(c.d,attrs,&config,1,&count)||!count)return env->NewStringUTF("EGL config");
    EGLint ctx[]={EGL_CONTEXT_CLIENT_VERSION,3,EGL_NONE},pb[]={EGL_WIDTH,8,EGL_HEIGHT,8,EGL_NONE};
    c.gl=eglCreateContext(c.d,config,EGL_NO_CONTEXT,ctx);c.surface=eglCreatePbufferSurface(c.d,config,pb);
    if(!c.gl||!c.surface||!eglMakeCurrent(c.d,c.surface,c.surface,c.gl))return env->NewStringUTF("EGL init");
    XrGraphicsBindingOpenGLESAndroidKHR binding{XR_TYPE_GRAPHICS_BINDING_OPENGL_ES_ANDROID_KHR,nullptr,c.d,config,c.gl};
    XrSessionCreateInfo si{XR_TYPE_SESSION_CREATE_INFO,&binding,0,id};CK(xrCreateSession(c.instance,&si,&c.session));
    XrReferenceSpaceCreateInfo sp{XR_TYPE_REFERENCE_SPACE_CREATE_INFO};sp.referenceSpaceType=XR_REFERENCE_SPACE_TYPE_VIEW;sp.poseInReferenceSpace.orientation.w=1;
    CK(xrCreateReferenceSpace(c.session,&sp,&c.space));
    EXT(xrCreateSwapchainAndroidSurfaceKHR);
    XrSwapchainCreateInfo sc{XR_TYPE_SWAPCHAIN_CREATE_INFO};sc.width=w;sc.height=h;sc.usageFlags=XR_SWAPCHAIN_USAGE_SAMPLED_BIT;
    jobject out=nullptr;CK(xrCreateSwapchainAndroidSurfaceKHR(c.session,&sc,&c.chain,&out));
    XrCompositionLayerQuad quad{XR_TYPE_COMPOSITION_LAYER_QUAD};quad.space=c.space;quad.eyeVisibility=XR_EYE_VISIBILITY_BOTH;
    quad.pose.orientation.w=1;quad.pose.position.z=-1.5f;
    quad.size.width=3.f*tanf(angle*0.00872664626f);quad.size.height=quad.size.width*h/w;
    quad.subImage.swapchain=c.chain;quad.subImage.imageRect.extent={w,h};
    const XrCompositionLayerBaseHeader* layer=(XrCompositionLayerBaseHeader*)&quad;
    auto type=XR_VIEW_CONFIGURATION_TYPE_PRIMARY_STEREO;
    XrEnvironmentBlendMode modes[16];uint32_t n;
    CK(xrEnumerateEnvironmentBlendModes(c.instance,id,type,16,&n,modes));
    if(!n)return env->NewStringUTF("No blend mode");
    auto blend=modes[0];
    for(uint32_t i=0;i<n;i++)if(modes[i]==XR_ENVIRONMENT_BLEND_MODE_ADDITIVE)blend=modes[i];
    bool running=false,attached=false;
    while(!env->CallBooleanMethod(obj,done)){
        XrEventDataBuffer event{XR_TYPE_EVENT_DATA_BUFFER};
        XrResult r=xrPollEvent(c.instance,&event);CK(r);
        if(r==XR_SUCCESS){
            if(event.type==XR_TYPE_EVENT_DATA_INSTANCE_LOSS_PENDING)break;
            if(event.type==XR_TYPE_EVENT_DATA_SESSION_STATE_CHANGED){
                auto state=((XrEventDataSessionStateChanged*)&event)->state;
                if(state==XR_SESSION_STATE_READY){
                    XrSessionBeginInfo begin{XR_TYPE_SESSION_BEGIN_INFO,nullptr,type};
                    CK(xrBeginSession(c.session,&begin));running=true;
                    if(!attached){env->CallVoidMethod(obj,ready,out);attached=true;}
                }
                if(state==XR_SESSION_STATE_STOPPING){CK(xrEndSession(c.session));running=false;}
                if(state==XR_SESSION_STATE_EXITING||state==XR_SESSION_STATE_LOSS_PENDING)break;
            }
            continue;
        }
        if(!running){usleep(10000);continue;}
        XrFrameState frame{XR_TYPE_FRAME_STATE};
        CK(xrWaitFrame(c.session,nullptr,&frame));CK(xrBeginFrame(c.session,nullptr));
        XrFrameEndInfo end{XR_TYPE_FRAME_END_INFO};
        end.displayTime=frame.predictedDisplayTime;end.environmentBlendMode=blend;
        if(frame.shouldRender){end.layerCount=1;end.layers=&layer;}
        CK(xrEndFrame(c.session,&end));
    }
    return env->NewStringUTF("");
}
