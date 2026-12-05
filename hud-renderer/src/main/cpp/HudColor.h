#pragma once
#include "HudMailbox.h"
#include <cmath>
namespace hud {
inline const std::array<std::uint8_t,256>& srgbDecodeTable() {
    static const auto table=[] {
        std::array<std::uint8_t,256> result{};
        for (int i=0;i<256;++i) {
            const double x=i/255.0;
            const double linear=x<=.04045?x/12.92:std::pow((x+.055)/1.055,2.4);
            result[i]=static_cast<std::uint8_t>(std::lround(linear*255));
        }
        return result;
    }();
    return table;
}
// Source RGB already encodes linear-premultiplied color. GL_RGBA8 expects
// linear bytes; GL_SRGB8_ALPHA8 expects encoded bytes. Alpha is never decoded.
inline void decodeForLinearTexture(const Pixels& encoded,Pixels& linear) {
    const auto& lut=srgbDecodeTable();
    linear.resize(encoded.size());
    for (std::size_t i=0;i<encoded.size();i+=4) {
        linear[i]=lut[encoded[i]];
        linear[i+1]=lut[encoded[i+1]];
        linear[i+2]=lut[encoded[i+2]];
        linear[i+3]=encoded[i+3];
    }
}
} // namespace hud
