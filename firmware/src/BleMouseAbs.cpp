#include "BleMouseAbs.h"

#include <HIDTypes.h>

static const uint8_t HID_REPORT_MAP[] = {

    USAGE_PAGE(1),       0x01,
    USAGE(1),            0x02,
    COLLECTION(1),       0x01,
    REPORT_ID(1),        0x01,
    USAGE(1),            0x01,
    COLLECTION(1),       0x00,

    USAGE_PAGE(1),       0x09,
    USAGE_MINIMUM(1),    0x01,
    USAGE_MAXIMUM(1),    0x05,
    LOGICAL_MINIMUM(1),  0x00,
    LOGICAL_MAXIMUM(1),  0x01,
    REPORT_SIZE(1),      0x01,
    REPORT_COUNT(1),     0x05,
    HIDINPUT(1),         0x02,

    REPORT_SIZE(1),      0x03,
    REPORT_COUNT(1),     0x01,
    HIDINPUT(1),         0x03,

    USAGE_PAGE(1),       0x01,
    USAGE(1),            0x30,
    USAGE(1),            0x31,
    LOGICAL_MINIMUM(1),  0x00,
    LOGICAL_MAXIMUM(2),  0xFF, 0x7F,
    REPORT_SIZE(1),      0x10,
    REPORT_COUNT(1),     0x02,
    HIDINPUT(1),         0x02,

    USAGE(1),            0x38,
    LOGICAL_MINIMUM(1),  0x81,
    LOGICAL_MAXIMUM(1),  0x7F,
    REPORT_SIZE(1),      0x08,
    REPORT_COUNT(1),     0x01,
    HIDINPUT(1),         0x06,

    END_COLLECTION(0),
    END_COLLECTION(0),

    USAGE_PAGE(1),       0x01,
    USAGE(1),            0x06,
    COLLECTION(1),       0x01,
    REPORT_ID(1),        0x02,

    USAGE_PAGE(1),       0x07,
    USAGE_MINIMUM(1),    0xE0,
    USAGE_MAXIMUM(1),    0xE7,
    LOGICAL_MINIMUM(1),  0x00,
    LOGICAL_MAXIMUM(1),  0x01,
    REPORT_SIZE(1),      0x01,
    REPORT_COUNT(1),     0x08,
    HIDINPUT(1),         0x02,

    REPORT_COUNT(1),     0x01,
    REPORT_SIZE(1),      0x08,
    HIDINPUT(1),         0x01,

    REPORT_COUNT(1),     0x06,
    REPORT_SIZE(1),      0x08,
    LOGICAL_MINIMUM(1),  0x00,
    LOGICAL_MAXIMUM(1),  0x65,
    USAGE_MINIMUM(2),    0x00, 0x00,
    USAGE_MAXIMUM(2),    0x65, 0x00,
    HIDINPUT(1),         0x00,

    END_COLLECTION(0)
};

BleMouseAbs::BleMouseAbs(const std::string &deviceName,
                         const std::string &manufacturer,
                         uint8_t batteryLevel)
    : _deviceName(deviceName),
      _manufacturer(manufacturer),
      _batteryLevel(batteryLevel) {}

void BleMouseAbs::begin() {
  xTaskCreate(taskServer, "ble-abs-mouse", 20000, this, 5, nullptr);
}

bool BleMouseAbs::isConnected() {
  return _callbacks.connected;
}

void BleMouseAbs::setButtons(uint8_t buttons) {
  _buttons = buttons & 0x1F;
  sendReport();
}

void BleMouseAbs::moveAbs(uint16_t x, uint16_t y, int8_t wheel) {
  _x = x > 32767 ? 32767 : x;
  _y = y > 32767 ? 32767 : y;
  sendReportWithWheel(wheel);
}

void BleMouseAbs::sendReport() {
  sendReportWithWheel(0);
}

void BleMouseAbs::sendReportWithWheel(int8_t wheel) {
  if (_input == nullptr || !_callbacks.connected) {
    return;
  }
  uint8_t report[6];
  report[0] = _buttons;
  report[1] = (uint8_t)(_x & 0xFF);
  report[2] = (uint8_t)(_x >> 8);
  report[3] = (uint8_t)(_y & 0xFF);
  report[4] = (uint8_t)(_y >> 8);
  report[5] = (uint8_t)wheel;
  _input->setValue(report, sizeof(report));
  _input->notify();
}

void BleMouseAbs::keyboard(uint8_t modifiers, const uint8_t keys[6]) {
  if (_keyboard == nullptr || !_callbacks.connected) {
    return;
  }
  uint8_t report[8];
  report[0] = modifiers;
  report[1] = 0;
  for (int i = 0; i < 6; i++) {
    report[2 + i] = keys[i];
  }
  _keyboard->setValue(report, sizeof(report));
  _keyboard->notify();
}

void BleMouseAbs::taskServer(void *param) {
  BleMouseAbs *self = static_cast<BleMouseAbs *>(param);

  BLEDevice::init(self->_deviceName);
  BLEServer *server = BLEDevice::createServer();
  server->setCallbacks(&self->_callbacks);

  self->_hid = new BLEHIDDevice(server);
  self->_input = self->_hid->inputReport(1);
  self->_keyboard = self->_hid->inputReport(2);

  self->_hid->manufacturer()->setValue(self->_manufacturer);
  self->_hid->pnp(0x02, 0xe502, 0xa111, 0x0210);
  self->_hid->hidInfo(0x00, 0x02);

  BLESecurity *security = new BLESecurity();
  security->setAuthenticationMode(ESP_LE_AUTH_BOND);

  self->_hid->reportMap((uint8_t *)HID_REPORT_MAP, sizeof(HID_REPORT_MAP));
  self->_hid->startServices();

  BLEAdvertising *advertising = server->getAdvertising();
  advertising->setAppearance(HID_MOUSE);
  advertising->addServiceUUID(self->_hid->hidService()->getUUID());
  advertising->start();
  self->_hid->setBatteryLevel(self->_batteryLevel);

  vTaskDelay(portMAX_DELAY);
}
