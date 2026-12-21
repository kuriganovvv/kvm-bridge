#ifndef BLE_MOUSE_ABS_H
#define BLE_MOUSE_ABS_H

#include <Arduino.h>
#include <BLEDevice.h>
#include <BLEServer.h>
#include <BLEHIDDevice.h>
#include <BLECharacteristic.h>

class BleMouseAbs {
 public:
  BleMouseAbs(const std::string &deviceName, const std::string &manufacturer,
              uint8_t batteryLevel = 100);

  void begin();
  bool isConnected();

  void setButtons(uint8_t buttons);

  void moveAbs(uint16_t x, uint16_t y, int8_t wheel);

  void keyboard(uint8_t modifiers, const uint8_t keys[6]);

  uint8_t getButtons() const { return _buttons; }

 private:
  class ServerCallbacks : public BLEServerCallbacks {
   public:
    volatile bool connected = false;
    void onConnect(BLEServer *server) override { connected = true; }
    void onDisconnect(BLEServer *server) override { connected = false; }
  };

  static void taskServer(void *param);
  void sendReport();
  void sendReportWithWheel(int8_t wheel);

  std::string _deviceName;
  std::string _manufacturer;
  uint8_t _batteryLevel;
  ServerCallbacks _callbacks;
  BLEHIDDevice *_hid = nullptr;
  BLECharacteristic *_input = nullptr;
  BLECharacteristic *_keyboard = nullptr;
  uint8_t _buttons = 0;
  uint16_t _x = 16383;
  uint16_t _y = 16383;
};

#endif
