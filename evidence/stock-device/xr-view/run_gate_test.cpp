#include "RunGate.h"
#include <cassert>
int main() {
    RunGate gate;
    assert(!gate.active(0));
    auto first = gate.begin();
    assert(gate.active(first));
    gate.cancel(first);
    assert(!gate.active(first));
    auto second = gate.begin();
    assert(gate.active(second));
    gate.cancel(first);
    assert(gate.active(second));
    auto third = gate.begin();
    assert(!gate.active(second));
    gate.cancel(second);
    assert(gate.active(third));
    gate.cancel(third);
    assert(!gate.active(third));
}
