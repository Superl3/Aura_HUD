#include "HudMailbox.h"
#include "TrackingPolicy.h"
#include "JointAbi.h"
#include "FrameMetrics.h"
#include <cstdlib>
#include <stdexcept>
#include "OptionalHands.h"
#include "HudColor.h"
#define CHECK(x) do { if (!(x)) { std::cerr << __FILE__ << ':' << __LINE__ << " failed: " #x << '\n'; std::abort(); } } while (false)
#include <iostream>
#include <thread>

int main() {
    using namespace hud;
    Mailbox m;
    CHECK(!m.active(0));
    auto a=m.begin();
    CHECK(a && !m.begin() && m.enter(a) && !m.enter(a));
    CHECK(!submitLayer(true,false,m.read(a),0));
    auto p=std::make_shared<Pixels>(byteCount,0);
    CHECK(!m.publish(a,std::make_shared<Pixels>(3,0)));
    CHECK(m.publish(a,p));
    auto s=m.read(a);
    CHECK(needsUpload(s,0) && !submitLayer(true,false,s,0));
    auto uploaded=s.revision;
    CHECK(submitLayer(true,false,s,uploaded));
    CHECK(!submitLayer(false,false,s,uploaded));
    CHECK(!submitLayer(true,true,s,uploaded));
    CHECK(m.place(a,-.13f,1.25f) && !m.place(a,0,2));
    CHECK(!needsUpload(m.read(a),uploaded));
    CHECK(m.publish(a,nullptr));
    CHECK(!submitLayer(true,false,m.read(a),uploaded));
    CHECK(m.publish(a,p));
    CHECK(needsUpload(m.read(a),uploaded));
    // Cancel does not release resource ownership. Stale cancellation and publish
    // cannot mutate the next run, even when delivered on another thread.
    m.cancel(a);
    CHECK(m.owns(a)); // cancellation is not teardown
    CHECK(!m.active(a) && !m.begin() && !m.publish(a,p));
    m.finish(a);
    CHECK(!m.owns(a));
    auto b=m.begin(); CHECK(b && b!=a && m.enter(b));
    std::thread stale([&]{m.cancel(a);m.finish(a);CHECK(!m.publish(a,p));});
    stale.join();
    CHECK(m.active(b) && !m.read(b).pixels);
    for(int i=0;i<100;++i) {
        CHECK(m.publish(b,p));
        auto rev=m.read(b).revision;
        CHECK(submitLayer(true,false,m.read(b),rev));
        CHECK(m.publish(b,nullptr));
        CHECK(!submitLayer(true,false,m.read(b),rev));
    }
    m.cancel(b); m.finish(b);
    auto c=m.begin(); CHECK(c && m.active(c));
    m.cancel(c); // stopped before worker starts
    CHECK(m.enter(c) && !m.active(c));
    m.finish(c); CHECK(m.begin());
    LocalResetGate reset;
    CHECK(reset.allow(10));
    reset.change(100); reset.change(200);
    CHECK(!reset.allow(99) && !reset.allow(100) && !reset.allow(199));
    CHECK(reset.allow(200) && reset.allow(201));
    CHECK(handsSupported(true,true,true,true));
    CHECK(!handsSupported(false,true,true,true));
    CHECK(!handsSupported(true,false,true,true));
    CHECK(!handsSupported(true,true,false,true));
    CHECK(!handsSupported(true,true,true,false));
    CHECK(maySample(true,true,1,0)); // Support known even if permission denied.
    CHECK(!maySample(true,true,-1,3));
    CHECK(!maySample(true,true,1,-1));
    CHECK(!maySample(false,true,1,3));
    CHECK(!maySample(true,false,1,3));
    CHECK(generationChanged(1,3,2,3)); // pause/resume between frames
    CHECK(generationChanged(1,3,1,1)); // permission revoked
    CHECK(!generationChanged(1,3,1,3));
    CHECK(ownerTeardownConfirmed(false,false,false,false));
    CHECK(ownerTeardownConfirmed(true,true,true,false)); // parent releases children
    CHECK(!ownerTeardownConfirmed(true,false,true,true)); // conservative quarantine
    CHECK(!ownerTeardownConfirmed(true,false,true,false));
    CHECK(!ownerTeardownConfirmed(false,false,true,false));
    CHECK(selectBlend(true,true)==Blend::Additive);
    CHECK(selectBlend(false,true)==Blend::Alpha);
    CHECK(selectBlend(false,false)==Blend::Unavailable);
    // The original image stays immutable while an upload owns a snapshot.
    Mailbox pool;
    auto owner=pool.begin();
    auto first=pool.acquireWritable(owner);
    CHECK(first && first->size()==byteCount);
    (*first)[0]=17;
    const auto* firstAddress=first.get();
    CHECK(pool.publish(owner,std::move(first)));
    auto held=pool.read(owner);
    auto second=pool.acquireWritable(owner);
    CHECK(second && second.get()!=firstAddress);
    (*second)[0]=23;
    const auto* secondAddress=second.get();
    CHECK(pool.publish(owner,std::move(second)));
    auto transient=pool.acquireWritable(owner);
    CHECK(transient && transient.get()!=firstAddress && transient.get()!=secondAddress);
    CHECK((*held.pixels)[0]==17 && (*pool.read(owner).pixels)[0]==23);
    held={};
    auto reused=pool.acquireWritable(owner);
    CHECK(reused.get()==firstAddress);
    pool.cancel(owner);
    CHECK(!pool.acquireWritable(owner));
    pool.finish(owner);
    auto fresh=pool.begin();
    CHECK(fresh!=owner && !pool.acquireWritable(owner));
    CHECK(pool.acquireWritable(fresh));
    pool.finish(fresh);

    // OpenXR flags and 26-joint sidecar remain independent of the legacy ABI.
    struct Pose { struct {float x,y,z;} position; struct {float x,y,z,w;} orientation; };
    Pose pose{{1,2,3},{4,5,6,7}};
    std::array<int,fullPoseCount> jf{};
    std::array<float,fullPoseCount*poseWidth> jv{};
    CHECK(jointSlot(0,0)==0 && jointSlot(1,0)==26 && jointSlot(1,25)==51);
    packPose(jf,jv,jointSlot(1,25),2|8,pose);
    CHECK(jf[51]==10 && jv[51*7]==1 && std::isnan(jv[51*7+3]));
    packPose(jf,jv,jointSlot(0,0),1|4,pose);
    CHECK(jf[0]==5 && std::isnan(jv[0]) && jv[3]==4 && jv[6]==7);
    packPose(jf,jv,jointSlot(0,0),0,pose);
    for (int i=0;i<7;++i) CHECK(std::isnan(jv[i]));

    CHECK(maySubmit(true,true,false)); // VISIBLE and FOCUSED both eligible
    CHECK(!maySubmit(true,false,false) && !maySubmit(false,true,false) && !maySubmit(true,true,true));
    FrameMetrics metrics;
    for(int i=0;i<300;++i) {
        metrics.tracking.add(2000);
        metrics.finish(i==0,i<200,i<100,13'888'888);
    }
    CHECK(metrics.reportDue() && metrics.frames==300 && metrics.rendered==1);
    CHECK(metrics.skipped==100 && metrics.focused==100 && metrics.period.meanUs()==13888);
    CHECK(metrics.tracking.meanUs()==2 && metrics.tracking.maxUs()==2);
    metrics={};
    CHECK(!metrics.reportDue() && metrics.tracking.meanUs()==0);
    // Real production upload predicate under publish-during-upload, hide,
    // cancel and hide->show races. No stale pixels can cross a hide barrier.
    Mailbox race;
    auto t=race.begin();
    CHECK(race.enter(t));
    CHECK(race.publish(t,p));
    auto uploading=race.read(t);
    CHECK(race.publish(t,p));
    UploadedRevision stamp;
    stamp.record(uploading);
    CHECK(stamp.draw(true,race.read(t)));
    CHECK(needsUpload(race.read(t),stamp.revision));
    CHECK(race.publish(t,nullptr));
    CHECK(!stamp.draw(true,race.read(t)));
    CHECK(race.publish(t,p));
    CHECK(!stamp.draw(true,race.read(t)));
    stamp.record(race.read(t));
    CHECK(stamp.draw(true,race.read(t)));
    CHECK(!stamp.draw(false,race.read(t)));
    race.cancel(t);
    CHECK(!stamp.draw(true,race.read(t)));
    CHECK(!race.begin());
    race.finish(t);

    // Production lifecycle calls: same session begins/ends twice, no owner
    // release or begin on duplicate READY, no start after cancellation.
    SessionCycle cycle;
    int begins=0,ends=0,suspends=0,retires=0;
    auto event=[&](SessionEvent state,bool active=true,bool exiting=false) {
        return cycle.event(state,active,exiting,[&]{++begins;},[&]{++ends;},
                           [&]{++suspends;},[&]{++retires;});
    };
    CHECK(cycle.awaitingInitialReady());
    CHECK(event(SessionEvent::Ready)==SessionDisposition::Continue);
    CHECK(event(SessionEvent::Ready)==SessionDisposition::Continue);
    CHECK(cycle.running() && begins==1);
    CHECK(event(SessionEvent::Stopping)==SessionDisposition::Continue);
    CHECK(event(SessionEvent::Other)==SessionDisposition::Continue); // IDLE
    CHECK(!cycle.running() && !cycle.awaitingInitialReady() && ends==1 && suspends==1);
    CHECK(event(SessionEvent::Ready)==SessionDisposition::Continue);
    CHECK(cycle.running() && begins==2);
    CHECK(event(SessionEvent::Ready,false)==SessionDisposition::Continue); // duplicate while running
    CHECK(event(SessionEvent::Stopping,false,true)==SessionDisposition::Exit);
    CHECK(event(SessionEvent::Ready,false)==SessionDisposition::Exit);
    CHECK(!cycle.running() && begins==2 && ends==2 && suspends==2);
    CHECK(event(SessionEvent::Loss)==SessionDisposition::RuntimeLoss);
    CHECK(event(SessionEvent::Exiting)==SessionDisposition::Exit);
    CHECK(retires==2 && begins==2 && ends==2);
    CHECK(xrLoss(3,3,-17,-13) && xrLoss(-17,3,-17,-13) && xrLoss(-13,3,-17,-13));
    CHECK(!xrLoss(-1,3,-17,-13) && !xrLoss(0,3,-17,-13));

    // The same child-handle owner used by TrackingSampler: second create
    // fails, partial cleanup; locate fails; destroy fails and is quarantined.
    OptionalHands<int> createFailure;
    createFailure.configure(true);
    int created=0,destroyed=0;
    auto destroy=[&](int h){ CHECK(h>0); ++destroyed; return true; };
    CHECK(!createFailure.ensure([&](int i,int& h){ ++created; h=i+1; return i==0; },destroy));
    CHECK(created==2 && destroyed==1 && !createFailure.supported());
    CHECK(!createFailure.ensure([&](int,int&){ ++created; return true; },destroy));
    CHECK(created==2);
    OptionalHands<int> locateFailure;
    locateFailure.configure(true);
    auto create=[](int i,int& h){h=i+1;return true;};
    CHECK(locateFailure.ensure(create,destroy));
    CHECK(locateFailure.locate(0,[](int h){return h==1;},destroy));
    CHECK(!locateFailure.locate(1,[](int){return false;},destroy));
    CHECK(!locateFailure.supported() && destroyed==3);
    OptionalHands<int> destroyFailure;
    destroyFailure.configure(true);
    CHECK(destroyFailure.ensure(create,destroy));
    int attempted=0;
    destroyFailure.suspend([&](int h){++attempted;return h==2;});
    CHECK(attempted==2 && !destroyFailure.supported());
    destroyFailure.suspend([&](int){++attempted;return false;});
    CHECK(attempted==2);
    destroyFailure.cleanup([&](int h){CHECK(h==1);++attempted;return true;});
    CHECK(attempted==3);
    OptionalHands<int> loss;
    loss.configure(true);
    bool fatal=false;
    try {
        loss.ensure([](int i,int& h){if(i==1) throw std::runtime_error("session loss");h=1;return true;},destroy);
    } catch(const std::runtime_error&) {fatal=true;}
    CHECK(fatal);
    loss.cleanup(destroy);
    CHECK(destroyed==4);
    Pixels encoded{0,128,255,255,188,93,0,128}, linear;
    decodeForLinearTexture(encoded,linear);
    CHECK(linear==Pixels({0,55,255,255,128,28,0,128}));
    const auto& lut=srgbDecodeTable();
    for (int i=1;i<256;++i) CHECK(lut[i]>=lut[i-1]);
    // R3-15: actual production mailbox, exact preview and continuity.
    // A CPU publish, successful upload, or READY alone must never grant.
    Mailbox approval;
    auto run=approval.begin();
    CHECK(approval.enter(run));
    using C=std::chrono::steady_clock;
    auto now=C::now();
    auto at=[&](int ms){return now+std::chrono::milliseconds(ms);};
    CHECK(approval.requestPreview(run,101));
    CHECK(approval.publish(run,p,101));
    UploadedRevision prompt;
    prompt.record(approval.read(run));
    CHECK(!approval.presentationReceipt(run,101,at(0)));
    CHECK(!approval.presentationReceipt(run,102,at(0)));
    // Runtime callback represents only successful xrEndFrame on focused layer.
    approval.submitted(run,prompt.preview,prompt.hideEpoch,at(1));
    auto receipt=approval.presentationReceipt(run,101,at(1));
    CHECK(receipt>0);
    CHECK(approval.publish(run,p,101)); // feedback redraw of exact prompt
    approval.submitted(run,prompt.preview,prompt.hideEpoch,at(20));
    CHECK(approval.presentationReceipt(run,101,at(20))==receipt);
    // Focus loss/STOPPING/IDLE or shouldRender=false: immediately revoke.
    approval.invalidatePresentation(run);
    CHECK(!approval.presentationReceipt(run,101,at(21)));
    approval.submitted(run,prompt.preview,prompt.hideEpoch,at(22));
    auto restored=approval.presentationReceipt(run,101,at(22));
    CHECK(restored>0 && restored!=receipt);
    CHECK(!approval.presentationReceipt(run,101,at(273))); // stalled loop
    approval.submitted(run,prompt.preview,prompt.hideEpoch,at(274));
    auto afterStall=approval.presentationReceipt(run,101,at(274));
    CHECK(afterStall>0 && afterStall!=restored);
    // New approval ticket with identical text: declaration fences old upload.
    CHECK(approval.requestPreview(run,102));
    CHECK(!approval.read(run).pixels);
    CHECK(!approval.publish(run,p,101));
    CHECK(approval.publish(run,p,102));
    approval.submitted(run,prompt.preview,prompt.hideEpoch,at(275));
    CHECK(!approval.presentationReceipt(run,102,at(275)));
    prompt.record(approval.read(run));
    approval.submitted(run,prompt.preview,prompt.hideEpoch,at(276));
    CHECK(approval.presentationReceipt(run,102,at(276))>0);
    // Hide -> show with the same prompt ID cannot resurrect in-flight frame.
    CHECK(approval.publish(run,nullptr,102));
    CHECK(!approval.presentationReceipt(run,102,at(277)));
    CHECK(approval.publish(run,p,102));
    approval.submitted(run,prompt.preview,prompt.hideEpoch,at(278));
    CHECK(!approval.presentationReceipt(run,102,at(278)));
    prompt.record(approval.read(run));
    approval.submitted(run,prompt.preview,prompt.hideEpoch,at(279));
    CHECK(approval.presentationReceipt(run,102,at(279))>0);
    CHECK(approval.requestPreview(run,0));
    CHECK(approval.publish(run,p)); // ordinary nonapproval page
    CHECK(!approval.presentationReceipt(run,102,at(280)));
    CHECK(approval.requestPreview(run,103));
    CHECK(approval.publish(run,p,103));
    prompt.record(approval.read(run));
    approval.cancel(run);
    approval.submitted(run,prompt.preview,prompt.hideEpoch,at(281));
    CHECK(!approval.presentationReceipt(run,103,at(281)));
    approval.finish(run);
    auto replacement=approval.begin();
    CHECK(replacement!=run && approval.requestPreview(replacement,103));
    CHECK(approval.publish(replacement,p,103));
    approval.submitted(run,prompt.preview,prompt.hideEpoch,at(282));
    CHECK(!approval.presentationReceipt(replacement,103,at(282)));
    approval.finish(replacement);
    // Actual end-frame boundary called by render(): injected return status,
    // eligibility, and hide racing the call. No receipt until success returns.
    Mailbox boundary;
    auto bt=boundary.begin();
    CHECK(boundary.enter(bt) && boundary.requestPreview(bt,201) && boundary.publish(bt,p,201));
    UploadedRevision uploadedPreview;
    uploadedPreview.record(boundary.read(bt));
    CHECK(finishPresentedFrame(boundary,bt,uploadedPreview,true,[&] {
        CHECK(!boundary.presentationReceipt(bt,201)); return 0;
    },0)==0);
    auto br=boundary.presentationReceipt(bt,201);
    CHECK(br>0);
    CHECK(finishPresentedFrame(boundary,bt,uploadedPreview,false,[&] {
        CHECK(!boundary.presentationReceipt(bt,201)); return 0;
    },0)==0);
    CHECK(!boundary.presentationReceipt(bt,201));
    CHECK(finishPresentedFrame(boundary,bt,uploadedPreview,true,[]{return -1;},0)==-1);
    CHECK(!boundary.presentationReceipt(bt,201));
    CHECK(finishPresentedFrame(boundary,bt,uploadedPreview,true,[]{return 3;},0)==3);
    CHECK(!boundary.presentationReceipt(bt,201)); // positive non-success is not proof
    CHECK(finishPresentedFrame(boundary,bt,uploadedPreview,true,[]{return 0;},0)==0);
    CHECK(boundary.presentationReceipt(bt,201)!=br);
    CHECK(finishPresentedFrame(boundary,bt,uploadedPreview,true,[&]{
        CHECK(boundary.publish(bt,nullptr,201));
        CHECK(boundary.publish(bt,p,201)); // hide->show during endFrame
        return 0;
    },0)==0);
    CHECK(!boundary.presentationReceipt(bt,201));
    uploadedPreview.record(boundary.read(bt));
    CHECK(finishPresentedFrame(boundary,bt,uploadedPreview,true,[]{return 0;},0)==0);
    bool endException=false;
    try { finishPresentedFrame(boundary,bt,uploadedPreview,true,[]()->int{
        throw std::runtime_error("endFrame");
    },0); } catch(const std::runtime_error&) { endException=true; }
    CHECK(endException && !boundary.presentationReceipt(bt,201));
    boundary.finish(bt);
    std::cout << "native mailbox/frame/lifecycle/optional tracking/color/approval: PASS\n";
}
