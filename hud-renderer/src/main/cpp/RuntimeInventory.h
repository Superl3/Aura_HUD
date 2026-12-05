#pragma once
// Included after native_hud.cpp defines LOG/check. Only startup queries, no new
// session, no action-set attachment, no optional extension enablement or permissions.
void logCoreInventory(XrInstance instance,XrSystemId system) {
    XrInstanceProperties ip{XR_TYPE_INSTANCE_PROPERTIES};
    XrResult result=xrGetInstanceProperties(instance,&ip);
    if (result==XR_SUCCESS)
        LOG("XR_CAP RUNTIME %s %u.%u.%u",ip.runtimeName,
            static_cast<unsigned>(XR_VERSION_MAJOR(ip.runtimeVersion)),
            static_cast<unsigned>(XR_VERSION_MINOR(ip.runtimeVersion)),
            static_cast<unsigned>(XR_VERSION_PATCH(ip.runtimeVersion)));
    else LOG("XR_CAP QUERY_ERROR instance_properties %d",result);
    uint32_t count=0;
    result=xrEnumerateViewConfigurations(instance,system,0,&count,nullptr);
    if (result==XR_SUCCESS && count>0 && count<=64) {
        std::vector<XrViewConfigurationType> configs(count);
        result=xrEnumerateViewConfigurations(instance,system,count,&count,configs.data());
        if (result==XR_SUCCESS) {
            configs.resize(count);
            for (auto config:configs) {
                XrViewConfigurationProperties vp{XR_TYPE_VIEW_CONFIGURATION_PROPERTIES};
                result=xrGetViewConfigurationProperties(instance,system,config,&vp);
                if (result==XR_SUCCESS)
                    LOG("XR_CAP VIEW_CONFIG %d fovMutable=%u",static_cast<int>(config),vp.fovMutable);
                else LOG("XR_CAP QUERY_ERROR view_properties %d",result);
                uint32_t views=0;
                result=xrEnumerateViewConfigurationViews(instance,system,config,0,&views,nullptr);
                if (result==XR_SUCCESS && views>0 && views<=16) {
                    std::vector<XrViewConfigurationView> list(views,{XR_TYPE_VIEW_CONFIGURATION_VIEW});
                    result=xrEnumerateViewConfigurationViews(instance,system,config,views,&views,list.data());
                    if (result==XR_SUCCESS) {
                        list.resize(views);
                        for (uint32_t i=0;i<views;++i) {
                            const auto& v=list[i];
                            LOG("XR_CAP VIEW %d %u recommended=%ux%u max=%ux%u samples=%u/%u",
                                static_cast<int>(config),i,v.recommendedImageRectWidth,
                                v.recommendedImageRectHeight,v.maxImageRectWidth,v.maxImageRectHeight,
                                v.recommendedSwapchainSampleCount,v.maxSwapchainSampleCount);
                        }
                    } else LOG("XR_CAP QUERY_ERROR view_list %d",result);
                } else LOG("XR_CAP QUERY_ERROR view_count %d count=%u",result,views);
            }
        } else LOG("XR_CAP QUERY_ERROR view_configs %d",result);
    } else LOG("XR_CAP QUERY_ERROR view_config_count %d count=%u",result,count);
    // Core entry points only: symbol resolution != supported binding/profile or usable action.
    for (const char* name: {"xrCreateActionSet","xrCreateAction","xrSuggestInteractionProfileBindings",
                            "xrAttachSessionActionSets","xrSyncActions","xrGetCurrentInteractionProfile",
                            "xrGetActionStatePose","xrCreateActionSpace"}) {
        PFN_xrVoidFunction fn=nullptr;
        result=xrGetInstanceProcAddr(instance,name,&fn);
        LOG("XR_CAP ACTION_SYMBOL %s result=%d resolved=%d",name,result,fn!=nullptr);
    }
}
