#pragma once
// Included by native_hud.cpp after XR/JNI declarations, check() and LOG.
// Standard headers are included at file scope in native_hud.cpp.
static_assert(XR_SPACE_LOCATION_ORIENTATION_VALID_BIT==1 &&
              XR_SPACE_LOCATION_POSITION_VALID_BIT==2 &&
              XR_SPACE_LOCATION_ORIENTATION_TRACKED_BIT==4 &&
              XR_SPACE_LOCATION_POSITION_TRACKED_BIT==8, "XR flag ABI");

static_assert(XR_HAND_JOINT_COUNT_EXT==hud::jointCount &&
              XR_HAND_JOINT_PALM_EXT==0 && XR_HAND_JOINT_WRIST_EXT==1 &&
              XR_HAND_JOINT_THUMB_TIP_EXT==hud::thumbTip &&
              XR_HAND_JOINT_INDEX_TIP_EXT==hud::indexTip &&
              XR_HAND_JOINT_MIDDLE_TIP_EXT==15 && XR_HAND_JOINT_RING_TIP_EXT==20 &&
              XR_HAND_JOINT_LITTLE_TIP_EXT==25, "XR joint order ABI");

class TrackingSampler {
    JNIEnv* env_;
    jobject callbacks_;
    jmethodID epochMethod_=nullptr, permission_=nullptr, startedMethod_=nullptr,
              endedMethod_=nullptr, frameMethod_=nullptr, fullMethod_=nullptr, extendedMethod_=nullptr;
    jintArray flagsArray_=nullptr;
    jfloatArray poseArray_=nullptr;
    jintArray jointFlagsArray_=nullptr;
    jfloatArray jointPoseArray_=nullptr;
    bool fullJoints_=false;
    XrSession session_=XR_NULL_HANDLE;
    XrSpace view_=XR_NULL_HANDLE, local_=XR_NULL_HANDLE;
    PFN_xrCreateHandTrackerEXT create_=nullptr;
    PFN_xrDestroyHandTrackerEXT destroy_=nullptr;
    PFN_xrLocateHandJointsEXT locate_=nullptr;
    hud::OptionalHands<XrHandTrackerEXT> hands_;
    bool headSupported_=false, started_=false;
    bool headRetryable_=false;
    unsigned headRearms_=0;
    bool localRetryable_=false, handCapability_=false;
    unsigned localRearms_=0;
    int previousPermissions_=-1;
    std::int64_t previousEpoch_=-1;
    hud::LocalResetGate resetGate_;

    void jniCheck() {
        if (env_->ExceptionCheck()) {
            env_->ExceptionClear();
            throw std::runtime_error("tracking JNI callback");
        }
    }
    std::int64_t epoch() {
        jlong value=env_->CallLongMethod(callbacks_,epochMethod_);
        jniCheck();
        return value;
    }
    int permissions() {
        jint mask=env_->CallIntMethod(callbacks_,permission_);
        jniCheck();
        return mask;
    }
    bool unchanged(std::int64_t expectedEpoch,int mask) {
        return epoch()==expectedEpoch && permissions()==mask && epoch()==expectedEpoch;
    }
    void start(std::int64_t lifecycleEpoch,int mask) {
        // Kotlin worker finally still ends generation if the start callback throws.
        env_->CallVoidMethod(callbacks_,startedMethod_,static_cast<jlong>(lifecycleEpoch),static_cast<jboolean>(headSupported_),
                            static_cast<jboolean>(hands_.supported()));
        jniCheck();
        started_=true;
        previousPermissions_=mask;
        previousEpoch_=lifecycleEpoch;
        fullJoints_=env_->CallBooleanMethod(callbacks_,fullMethod_,static_cast<jlong>(lifecycleEpoch));
        jniCheck();
        if (fullJoints_ && !jointFlagsArray_) {
            jointFlagsArray_=env_->NewIntArray(hud::fullPoseCount); jniCheck();
            jointPoseArray_=env_->NewFloatArray(hud::fullPoseCount*hud::poseWidth); jniCheck();
            require(jointFlagsArray_ && jointPoseArray_,"joint JNI arrays");
        }
    }
    // Optional XR features may fail without invalidating the core VIEW quad.
    // Loss (including the positive XR_SESSION_LOSS_PENDING result) is never swallowed.
    bool optional(XrResult result,const char* operation) {
        if (hud::xrLoss(result,XR_SESSION_LOSS_PENDING,XR_ERROR_SESSION_LOST,XR_ERROR_INSTANCE_LOST))
            check(result,operation);
        if (XR_FAILED(result)) {
            LOG("TRACKING_DEGRADED %s code=%d",operation,result);
            return false;
        }
        return true;
    }
    static bool transient(XrResult result) {
        // Unsupported/invalid handle/validation errors never re-arm.
        return result==XR_ERROR_TIME_INVALID || result==XR_ERROR_RUNTIME_FAILURE ||
               result==XR_ERROR_LIMIT_REACHED || result==XR_ERROR_SESSION_NOT_RUNNING ||
               result==XR_ERROR_SESSION_NOT_READY;
    }
    bool createLocal() {
        if (local_) return true;
        XrReferenceSpaceCreateInfo info{XR_TYPE_REFERENCE_SPACE_CREATE_INFO};
        info.referenceSpaceType=XR_REFERENCE_SPACE_TYPE_LOCAL;
        info.poseInReferenceSpace.orientation.w=1;
        XrSpace candidate=XR_NULL_HANDLE;
        const XrResult result=xrCreateReferenceSpace(session_,&info,&candidate);
        if (!optional(result,"xrCreateReferenceSpace LOCAL") || !candidate) {
            // A failed call has no usable output. A non-null failed output
            // is ambiguous; never retry or adopt it.
            localRetryable_=candidate==XR_NULL_HANDLE && transient(result);
            return false;
        }
        local_=candidate;
        localRetryable_=false;
        return true;
    }
    bool destroyHand(XrHandTrackerEXT hand) {
        return optional(destroy_(hand),"xrDestroyHandTrackerEXT");
    }
    bool ensureHands(int mask) {
        if (!(mask&2)) return false;
        return hands_.ensure([&](int i,XrHandTrackerEXT& tracker) {
            XrHandTrackerCreateInfoEXT info{XR_TYPE_HAND_TRACKER_CREATE_INFO_EXT};
            info.hand=i==0?XR_HAND_LEFT_EXT:XR_HAND_RIGHT_EXT;
            info.handJointSet=XR_HAND_JOINT_SET_DEFAULT_EXT;
            const auto result=create_(session_,&info,&tracker);
            if (XR_FAILED(result)) hands_.failureMayRetry(transient(result));
            return optional(result,"xrCreateHandTrackerEXT");
        },[&](auto hand) { return destroyHand(hand); });
    }
    template<typename T> bool function(XrInstance instance,const char* name,T& out) {
        XrResult result=xrGetInstanceProcAddr(instance,name,reinterpret_cast<PFN_xrVoidFunction*>(&out));
        return optional(result,name) && out!=nullptr;
    }
public:
    TrackingSampler(JNIEnv* env,jobject callbacks):env_(env),callbacks_(callbacks) {
        auto cls=env_->GetObjectClass(callbacks_);
        jniCheck();
        require(cls!=nullptr,"tracking callbacks class");
        epochMethod_=env_->GetMethodID(cls,"epoch","()J"); jniCheck();
        permission_=env_->GetMethodID(cls,"permissionMask","()I"); jniCheck();
        startedMethod_=env_->GetMethodID(cls,"started","(JZZ)V"); jniCheck();
        endedMethod_=env_->GetMethodID(cls,"ended","()V"); jniCheck();
        frameMethod_=env_->GetMethodID(cls,"frame","(JJII[I[F)Z"); jniCheck();
        fullMethod_=env_->GetMethodID(cls,"wantsFullJoints","(J)Z"); jniCheck();
        extendedMethod_=env_->GetMethodID(cls,"frameExtended","(JJII[I[F[I[F)Z"); jniCheck();
        env_->DeleteLocalRef(cls);
        require(epochMethod_ && permission_ && startedMethod_ && endedMethod_ && frameMethod_ && fullMethod_ && extendedMethod_,
                "tracking callback ABI");
        flagsArray_=env_->NewIntArray(5); jniCheck();
        poseArray_=env_->NewFloatArray(35); jniCheck();
        require(flagsArray_ && poseArray_,"tracking JNI arrays");
    }
    ~TrackingSampler() {
        hands_.cleanup([&](auto hand) {
            XrResult result=destroy_(hand);
            if (result!=XR_SUCCESS) LOG("HAND_DESTROY_FAILURE %d",result);
            return result==XR_SUCCESS;
        });
        if (local_) {
            XrResult result=xrDestroySpace(local_);
            if (result!=XR_SUCCESS) LOG("LOCAL_DESTROY_FAILURE %d",result);
        }
        if (flagsArray_) env_->DeleteLocalRef(flagsArray_);
        if (poseArray_) env_->DeleteLocalRef(poseArray_);
        if (jointFlagsArray_) env_->DeleteLocalRef(jointFlagsArray_);
        if (jointPoseArray_) env_->DeleteLocalRef(jointPoseArray_);
    }
    void initialize(XrInstance instance,XrSession session,XrSpace view,
                    bool extension,bool systemHands) {
        session_=session; view_=view;
        uint32_t count=0;
        XR(xrEnumerateReferenceSpaces(session,0,&count,nullptr));
        std::vector<XrReferenceSpaceType> types(count);
        XR(xrEnumerateReferenceSpaces(session,count,&count,types.data()));
        types.resize(count);
        for (auto type:types) LOG("XR_CAP SPACE %d",static_cast<int>(type));
        if (std::find(types.begin(),types.end(),XR_REFERENCE_SPACE_TYPE_LOCAL)!=types.end())
            createLocal();
        headSupported_=local_!=XR_NULL_HANDLE;
        bool entryPoints=false;
        if (extension && systemHands && (local_ || localRetryable_)) {
            entryPoints=function(instance,"xrCreateHandTrackerEXT",create_) &&
                        function(instance,"xrDestroyHandTrackerEXT",destroy_) &&
                        function(instance,"xrLocateHandJointsEXT",locate_);
        }
        handCapability_=hud::handsSupported(true,extension,systemHands,entryPoints);
        hands_.configure(local_!=XR_NULL_HANDLE && handCapability_);
        LOG("TRACKING_SUPPORT head=%d hand=%d",headSupported_,hands_.supported());
    }
    void end() {
        if (!started_) return;
        started_=false;
        previousPermissions_=-1;
        previousEpoch_=-1;
        fullJoints_=false;
        env_->CallVoidMethod(callbacks_,endedMethod_);
        jniCheck();
    }
    void suspend() {
        end();
        hands_.suspend([&](auto hand) { return destroyHand(hand); });
    }
    void sessionBegan() {
        // STOPPING already retired the old generation. Only a new successful
        // begin can spend a retry; no per-frame or per-focus failure loop.
        end();
        if (!local_ && localRetryable_ && localRearms_<2) {
            ++localRearms_;
            if (createLocal()) {
                headSupported_=true;
                // LOCAL never previously existed; there are no old hand handles.
                hands_.configure(handCapability_);
                LOG("LOCAL_TRACKING_REARM attempt=%u",localRearms_);
            }
        }
        if (!headSupported_ && local_ && headRetryable_ && headRearms_<2) {
            ++headRearms_;
            headRetryable_=false;
            headSupported_=true;
            LOG("HEAD_TRACKING_REARM attempt=%u",headRearms_);
        }
        if (hands_.rearm()) LOG("HAND_TRACKING_REARM");
    }
    void referenceChange(XrTime changeTime) {
        end();
        resetGate_.change(changeTime);
    }
    void sample(XrTime time,bool focused,bool workerActive) {
        if (!focused || !workerActive) { suspend(); return; }
        auto lifecycleEpoch=epoch();
        if (lifecycleEpoch<0) { suspend(); return; }
        int mask=permissions();
        if (!hud::maySample(focused,workerActive,lifecycleEpoch,mask) ||
            epoch()!=lifecycleEpoch) { suspend(); return; }
        if (!resetGate_.allow(time)) { suspend(); return; }
        if (started_ && hud::generationChanged(previousEpoch_,previousPermissions_,lifecycleEpoch,mask))
            suspend();
        const bool previouslySupported=hands_.supported();
        if (!(mask&2)) hands_.suspend([&](auto hand) { return destroyHand(hand); });
        bool sampleHands=ensureHands(mask);
        if (previouslySupported!=hands_.supported()) end();
        if (!unchanged(lifecycleEpoch,mask)) { suspend(); return; }
        if (!started_) start(lifecycleEpoch,mask);
        std::array<jint,5> flags{};
        std::array<jfloat,35> values{};
        // No sidecar transfer or DTO allocation for legacy-only consumers.
        std::array<jint,hud::fullPoseCount> jointFlags;
        std::array<jfloat,hud::fullPoseCount*hud::poseWidth> jointValues;
        if (fullJoints_) {
            jointFlags.fill(0);
            jointValues.fill(std::numeric_limits<float>::quiet_NaN());
        }
        jint present=0;
        if (headSupported_ && (mask&1)) {
            XrSpaceLocation head{XR_TYPE_SPACE_LOCATION};
            XrResult result=xrLocateSpace(view_,local_,time,&head);
            if (hud::xrLoss(result,XR_SESSION_LOSS_PENDING,XR_ERROR_SESSION_LOST,XR_ERROR_INSTANCE_LOST))
                check(result,"xrLocateSpace VIEW in LOCAL");
            if (XR_FAILED(result) && !unchanged(lifecycleEpoch,mask)) { suspend(); return; }
            if (!optional(result,"xrLocateSpace VIEW in LOCAL")) {
                end(); headRetryable_=transient(result); headSupported_=false; return;
            }
            present|=1;
            hud::packPose(flags,values,0,head.locationFlags,head.pose);
        }
        if (sampleHands) {
            XrHandJointsLocateInfoEXT info{XR_TYPE_HAND_JOINTS_LOCATE_INFO_EXT};
            info.baseSpace=local_; info.time=time;
            for (int i=0;i<2;++i) {
                std::array<XrHandJointLocationEXT,XR_HAND_JOINT_COUNT_EXT> joints{};
                XrHandJointLocationsEXT locations{XR_TYPE_HAND_JOINT_LOCATIONS_EXT};
                locations.jointCount=static_cast<uint32_t>(joints.size());
                locations.jointLocations=joints.data();
                const bool located=hands_.locate(i,[&](auto hand) {
                    const auto result=locate_(hand,&info,&locations);
                    if (XR_FAILED(result)) hands_.failureMayRetry(transient(result));
                    return optional(result,"xrLocateHandJointsEXT");
                },[&](auto hand) { return destroyHand(hand); });
                if (!located) { end(); return; }
                // The JNI callback rechecks permission and epoch before delivery.
                present|=(2<<i);
                if (locations.isActive) {
                    present|=(8<<i);
                    const auto& thumb=joints[XR_HAND_JOINT_THUMB_TIP_EXT];
                    const auto& index=joints[XR_HAND_JOINT_INDEX_TIP_EXT];
                    hud::packPose(flags,values,1+2*i,thumb.locationFlags,thumb.pose);
                    hud::packPose(flags,values,2+2*i,index.locationFlags,index.pose);
                    if (fullJoints_) {
                        for(int j=0;j<hud::jointCount;++j) {
                            const auto& joint=joints[j];
                            hud::packPose(jointFlags,jointValues,hud::jointSlot(i,j),
                                          joint.locationFlags,joint.pose);
                        }
                    }
                }
            }
        }
        env_->SetIntArrayRegion(flagsArray_,0,5,flags.data()); jniCheck();
        env_->SetFloatArrayRegion(poseArray_,0,35,values.data()); jniCheck();
        jboolean delivered;
        if (fullJoints_) {
            env_->SetIntArrayRegion(jointFlagsArray_,0,hud::fullPoseCount,jointFlags.data()); jniCheck();
            env_->SetFloatArrayRegion(jointPoseArray_,0,hud::fullPoseCount*hud::poseWidth,jointValues.data()); jniCheck();
            delivered=env_->CallBooleanMethod(callbacks_,extendedMethod_,static_cast<jlong>(time),
                static_cast<jlong>(lifecycleEpoch),static_cast<jint>(mask),present,
                flagsArray_,poseArray_,jointFlagsArray_,jointPoseArray_);
        } else {
            delivered=env_->CallBooleanMethod(callbacks_,frameMethod_,static_cast<jlong>(time),
                static_cast<jlong>(lifecycleEpoch),static_cast<jint>(mask),present,flagsArray_,poseArray_);
        }
        jniCheck();
        if (!delivered) suspend();
    }
};
