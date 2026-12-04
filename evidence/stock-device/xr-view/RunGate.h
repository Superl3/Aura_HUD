#pragma once
#include <atomic>
#include <cstdint>

// Each Activity launch owns a distinct token. A destroyed Activity cannot
// cancel the next launch even if both run in the same Android process.
class RunGate {
 public:
  std::int64_t begin() noexcept { return ++generation_; }
  bool active(std::int64_t token) const noexcept {
    return token != 0 && generation_.load() == token;
  }
  void cancel(std::int64_t token) noexcept {
    if (token == 0) return;
    auto expected = token;
    generation_.compare_exchange_strong(expected, token + 1);
  }
 private:
  std::atomic<std::int64_t> generation_{0};
};
