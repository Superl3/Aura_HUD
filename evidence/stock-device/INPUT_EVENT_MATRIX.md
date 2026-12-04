# Input event matrix
- DEVICE_VERIFIED: IQS9150 reports MOUSE | TOUCHPAD in dumpsys input and source 0x10200a in ordinary app.
- DEVICE_VERIFIED: XREAL XREAL AURA, frames-virtual-keyboard, uinput_nav, gf-keys, gpio-keys listed by shell.
- IQS9150 ABS_MT_SLOT 0..6, ABS_MT_POSITION_X 0..1440, Y 0..2880, ABS_MT_PRESSURE 0..65535. Declared range only, not proven simultaneous touch capability.
- DEVICE_VERIFIED: SensorManager default sensors 1/4/11/15 found and registerListener returns true.
- Initial idle observation: INPUT_WINDOW_END motion=0 keys=0 sensorCounts={} after 10s. Superseded by interactive retest; initial cause unresolved.
- DEVICE_VERIFIED interactive test: 409 MotionEvents, 0 KeyEvents; first eight were ACTION_HOVER_MOVE (7), source 0x1002 (SOURCE_TOUCHSCREEN), one pointer. Exact physical input source and individual gesture mapping NOT_TESTED. 252 accelerometer, 251 gyroscope, 147 rotation vector, 147 game rotation vector callbacks (797 total). IMU callbacks are not XR head pose. NOT_TESTED: tap/swipe/pinch individually, native XR pose changes, controller event mapping.
