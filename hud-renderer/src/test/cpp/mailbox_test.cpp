#include "HudMailbox.h"
#include "TrackingPolicy.h"
#include <cassert>
#include <iostream>
#include <thread>

int main() {
    using namespace hud;
    Mailbox m;
    assert(!m.active(0));
    auto a=m.begin();
    assert(a && !m.begin() && m.enter(a) && !m.enter(a));
    assert(!submitLayer(true,false,m.read(a),0));
    auto p=std::make_shared<Pixels>(byteCount,0);
    assert(!m.publish(a,std::make_shared<Pixels>(3,0)));
    assert(m.publish(a,p));
    auto s=m.read(a);
    assert(needsUpload(s,0) && !submitLayer(true,false,s,0));
    auto uploaded=s.revision;
    assert(submitLayer(true,false,s,uploaded));
    assert(!submitLayer(false,false,s,uploaded));
    assert(!submitLayer(true,true,s,uploaded));
    assert(m.place(a,-.13f,1.25f) && !m.place(a,0,2));
    assert(!needsUpload(m.read(a),uploaded));
    assert(m.publish(a,nullptr));
    assert(!submitLayer(true,false,m.read(a),uploaded));
    assert(m.publish(a,p));
    assert(needsUpload(m.read(a),uploaded));
    // Cancel does not release resource ownership. Stale cancellation and publish
    // cannot mutate the next run, even when delivered on another thread.
    m.cancel(a);
    assert(m.owns(a)); // cancellation is not teardown
    assert(!m.active(a) && !m.begin() && !m.publish(a,p));
    m.finish(a);
    assert(!m.owns(a));
    auto b=m.begin(); assert(b && b!=a && m.enter(b));
    std::thread stale([&]{m.cancel(a);m.finish(a);assert(!m.publish(a,p));});
    stale.join();
    assert(m.active(b) && !m.read(b).pixels);
    for(int i=0;i<100;++i) {
        assert(m.publish(b,p));
        auto rev=m.read(b).revision;
        assert(submitLayer(true,false,m.read(b),rev));
        assert(m.publish(b,nullptr));
        assert(!submitLayer(true,false,m.read(b),rev));
    }
    m.cancel(b); m.finish(b);
    auto c=m.begin(); assert(c && m.active(c));
    m.cancel(c); // stopped before worker starts
    assert(m.enter(c) && !m.active(c));
    m.finish(c); assert(m.begin());
    LocalResetGate reset;
    assert(reset.allow(10));
    reset.change(100); reset.change(200);
    assert(!reset.allow(99) && !reset.allow(100) && !reset.allow(199));
    assert(reset.allow(200) && reset.allow(201));
    assert(handsSupported(true,true,true,true));
    assert(!handsSupported(false,true,true,true));
    assert(!handsSupported(true,false,true,true));
    assert(!handsSupported(true,true,false,true));
    assert(!handsSupported(true,true,true,false));
    assert(maySample(true,true,1,0)); // Support known even if permission denied.
    assert(!maySample(true,true,-1,3));
    assert(!maySample(true,true,1,-1));
    assert(!maySample(false,true,1,3));
    assert(!maySample(true,false,1,3));
    assert(generationChanged(1,3,2,3)); // pause/resume between frames
    assert(generationChanged(1,3,1,1)); // permission revoked
    assert(!generationChanged(1,3,1,3));
    assert(ownerTeardownConfirmed(false,false,false,false));
    assert(ownerTeardownConfirmed(true,true,true,false)); // parent releases children
    assert(!ownerTeardownConfirmed(true,false,true,true)); // conservative quarantine
    assert(!ownerTeardownConfirmed(true,false,true,false));
    assert(!ownerTeardownConfirmed(false,false,true,false));
    assert(selectBlend(true,true)==Blend::Additive);
    assert(selectBlend(false,true)==Blend::Alpha);
    assert(selectBlend(false,false)==Blend::Unavailable);
    std::cout << "native mailbox/frame policy: PASS\n";
}
