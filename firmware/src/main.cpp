#include <Arduino.h>
#include <BLEDevice.h>
#include <esp_log.h>

#include "BleMouseAbs.h"

static const uint8_t PIN_LED_BLUE  = 14;
static const uint8_t PIN_LED_GREEN = 12;
static const uint8_t PIN_LED_RED   = 13;
static const uint8_t PIN_LED_AUX   = 16;

static const uint8_t PIN_BTN_1 = 36;
static const uint8_t PIN_BTN_2 = 39;
static const uint8_t PIN_BTN_3 = 34;
static const uint8_t PIN_BTN_4 = 35;

static const uint8_t PIN_POT = 32;
static const uint8_t PIN_LDR = 33;

static const uint8_t SYNC1 = 0xAA;
static const uint8_t SYNC2 = 0x55;

enum FrameType : uint8_t {
  TYPE_MOUSE     = 1,
  TYPE_MODE      = 2,
  TYPE_STATUS    = 3,
  TYPE_BUTTON    = 4,
  TYPE_HEARTBEAT = 5,
  TYPE_KEY       = 6,
};

static const uint8_t MAX_PAYLOAD = 8;
static const uint8_t FRAME_BUF_SIZE = 64;

struct Frame {
  uint8_t type;
  uint8_t len;
  uint8_t payload[MAX_PAYLOAD];
};

static uint8_t crc8(const uint8_t *data, uint8_t len) {
  uint8_t crc = 0;
  for (uint8_t i = 0; i < len; i++) {
    crc ^= data[i];
    for (uint8_t b = 0; b < 8; b++) {
      crc = (crc & 0x80) ? (uint8_t)((crc << 1) ^ 0x07) : (uint8_t)(crc << 1);
    }
  }
  return crc;
}

static int payloadLenForRx(uint8_t type) {
  switch (type) {
    case TYPE_MOUSE:     return 6;
    case TYPE_MODE:      return 1;
    case TYPE_HEARTBEAT: return 0;
    case TYPE_KEY:       return 3;
    default:             return -1;
  }
}

class FrameParser {
 public:
  void reset() { _len = 0; }

  void push(uint8_t b) {
    if (_len >= FRAME_BUF_SIZE) {
      shift();
    }
    _buf[_len++] = b;
  }

  bool next(Frame &out) {
    while (_len >= 2) {
      if (_buf[0] != SYNC1) { shift(); continue; }
      if (_buf[1] != SYNC2) { shift(); continue; }
      if (_len < 3) return false;

      uint8_t type = _buf[2];
      int plen = payloadLenForRx(type);
      if (plen < 0) { shift(); continue; }

      uint8_t total = (uint8_t)(2 + 1 + plen + 1);
      if (_len < total) return false;

      uint8_t expected = crc8(&_buf[2], (uint8_t)(1 + plen));
      uint8_t actual = _buf[2 + 1 + plen];
      if (expected == actual) {
        out.type = type;
        out.len = (uint8_t)plen;
        for (int i = 0; i < plen; i++) out.payload[i] = _buf[3 + i];
        removePrefix(total);
        return true;
      }

      shift();
    }
    return false;
  }

 private:
  uint8_t _buf[FRAME_BUF_SIZE];
  uint8_t _len = 0;

  void shift() {
    if (_len == 0) return;
    for (uint8_t i = 1; i < _len; i++) _buf[i - 1] = _buf[i];
    _len--;
  }

  void removePrefix(uint8_t n) {
    if (n >= _len) { _len = 0; return; }
    for (uint8_t i = n; i < _len; i++) _buf[i - n] = _buf[i];
    _len = (uint8_t)(_len - n);
  }
};

static FrameParser parser;

static void sendFrame(uint8_t type, const uint8_t *payload, uint8_t len) {
  uint8_t buf[2 + 1 + MAX_PAYLOAD + 1];
  buf[0] = SYNC1;
  buf[1] = SYNC2;
  buf[2] = type;
  for (uint8_t i = 0; i < len; i++) buf[3 + i] = payload[i];
  buf[3 + len] = crc8(&buf[2], (uint8_t)(1 + len));
  Serial.write(buf, (size_t)(2 + 1 + len + 1));
}

static BleMouseAbs bleMouse("ESP32-KVM", "Maidanov", 100);

static bool modeB = false;
static bool wasBleConnected = false;
static bool everConnected = false;
static bool advPending = false;
static unsigned long lastAdvAttempt = 0;

static uint16_t pendingX = 16383;
static uint16_t pendingY = 16383;
static bool posDirty = false;
static int32_t pendingWheel = 0;
static uint8_t lastButtons = 0;
static unsigned long lastBleSend = 0;

static uint8_t keyMods = 0;
static uint8_t keySlots[6] = {0, 0, 0, 0, 0, 0};

static unsigned long lastHostFrame = 0;
static bool hostTimeout = false;

static uint8_t potValue = 128;
static uint8_t ldrValue = 0;
static unsigned long lastAnalog = 0;
static unsigned long lastStatus = 0;
static unsigned long lastButtonsPoll = 0;
static unsigned long lastLeds = 0;

static void clearKeyState(bool sendReport) {
  keyMods = 0;
  for (int i = 0; i < 6; i++) keySlots[i] = 0;
  if (sendReport && bleMouse.isConnected()) {
    bleMouse.keyboard(0, keySlots);
  }
}

static void clearMouseState(bool sendReport) {
  pendingWheel = 0;
  posDirty = false;
  lastButtons = 0;
  bleMouse.setButtons(0);
  clearKeyState(sendReport);

  if (sendReport && bleMouse.isConnected()) {
    bleMouse.moveAbs(pendingX, pendingY, 0);
  }
}

static void applyButtons(uint8_t newButtons) {
  newButtons &= 0x1F;
  if (newButtons == lastButtons) return;
  lastButtons = newButtons;
  bleMouse.setButtons(newButtons);
  posDirty = true;
}

static void bleConnectionTick() {
  bool now = bleMouse.isConnected();

  if (now != wasBleConnected) {
    wasBleConnected = now;
    if (now) {
      everConnected = true;
      advPending = false;
      clearMouseState(false);
    } else {
      clearMouseState(false);
      if (everConnected) {
        advPending = true;
        lastAdvAttempt = 0;
      }
    }
  }

  if (!now && advPending &&
      (lastAdvAttempt == 0 || millis() - lastAdvAttempt >= 2000)) {
    lastAdvAttempt = millis();
    BLEDevice::startAdvertising();
  }
}

static void bleMouseTick() {
  if (!bleMouse.isConnected()) return;

  unsigned long now = millis();
  if (now - lastBleSend < 12) return;

  if (!posDirty && pendingWheel == 0) return;
  lastBleSend = now;

  int8_t stepW = (int8_t)constrain(pendingWheel, (int32_t)-120, (int32_t)120);
  bleMouse.moveAbs(pendingX, pendingY, stepW);

  pendingWheel -= stepW;
  posDirty = false;
}

static void handleFrame(const Frame &f) {
  lastHostFrame = millis();
  hostTimeout = false;

  switch (f.type) {
    case TYPE_MOUSE: {
      if (!modeB || !bleMouse.isConnected()) break;

      applyButtons(f.payload[0]);

      uint16_t x = (uint16_t)((uint16_t)f.payload[1] |
                              ((uint16_t)f.payload[2] << 8));
      uint16_t y = (uint16_t)((uint16_t)f.payload[3] |
                              ((uint16_t)f.payload[4] << 8));
      pendingX = constrain(x, (uint16_t)0, (uint16_t)32767);
      pendingY = constrain(y, (uint16_t)0, (uint16_t)32767);
      posDirty = true;

      int8_t wheel = (int8_t)f.payload[5];
      pendingWheel = constrain(pendingWheel + (int32_t)wheel,
                               (int32_t)-2000, (int32_t)2000);
      break;
    }

    case TYPE_MODE: {
      modeB = (f.payload[0] != 0);

      clearMouseState(true);
      break;
    }

    case TYPE_HEARTBEAT:
      break;

    case TYPE_KEY: {
      if (!modeB || !bleMouse.isConnected()) break;

      keyMods = f.payload[0];
      uint8_t code = f.payload[1];
      bool down = (f.payload[2] != 0);

      if (code != 0) {
        if (down) {
          bool present = false;
          for (int i = 0; i < 6; i++) {
            if (keySlots[i] == code) present = true;
          }
          if (!present) {
            for (int i = 0; i < 6; i++) {
              if (keySlots[i] == 0) {
                keySlots[i] = code;
                break;
              }
            }
          }
        } else {
          for (int i = 0; i < 6; i++) {
            if (keySlots[i] == code) keySlots[i] = 0;
          }
        }
      }

      bleMouse.keyboard(keyMods, keySlots);
      break;
    }

    default:
      break;
  }
}

struct ButtonState {
  uint8_t pin;
  bool stable;
  bool lastRaw;
  unsigned long lastChange;
};

static ButtonState buttons[4] = {
  { PIN_BTN_1, true, true, 0 },
  { PIN_BTN_2, true, true, 0 },
  { PIN_BTN_3, true, true, 0 },
  { PIN_BTN_4, true, true, 0 },
};

static void buttonsInit() {
  for (int i = 0; i < 4; i++) {
    pinMode(buttons[i].pin, INPUT);
    bool raw = digitalRead(buttons[i].pin);
    buttons[i].stable = raw;
    buttons[i].lastRaw = raw;
  }
}

static void sendButtonEvent(uint8_t id) {
  uint8_t p[1] = { id };
  sendFrame(TYPE_BUTTON, p, 1);
}

static void buttonsPoll() {
  unsigned long now = millis();
  if (now - lastButtonsPoll < 5) return;
  lastButtonsPoll = now;

  for (int i = 0; i < 4; i++) {
    bool raw = digitalRead(buttons[i].pin);
    if (raw != buttons[i].lastRaw) {
      buttons[i].lastRaw = raw;
      buttons[i].lastChange = now;
    } else if (raw != buttons[i].stable &&
               now - buttons[i].lastChange >= 30) {
      buttons[i].stable = raw;

      if (buttons[i].stable == LOW) {
        uint8_t id = (uint8_t)(i + 1);
        sendButtonEvent(id);

        if (id == 3) {
          if (!bleMouse.isConnected()) {
            advPending = true;
            lastAdvAttempt = 0;
          }
        }
      }
    }
  }
}

static void analogInit() {
  analogReadResolution(12);
  analogSetPinAttenuation(PIN_POT, ADC_11db);
  analogSetPinAttenuation(PIN_LDR, ADC_11db);
}

static int readAvg(uint8_t pin, int n) {
  uint32_t sum = 0;
  for (int i = 0; i < n; i++) {
    sum += (uint32_t)analogRead(pin);
    delayMicroseconds(100);
  }
  return (int)(sum / (uint32_t)n);
}

static void analogTick() {
  unsigned long now = millis();
  if (now - lastAnalog < 100) return;
  lastAnalog = now;

  int potRaw = readAvg(PIN_POT, 8);
  int ldrRaw = readAvg(PIN_LDR, 8);

  potValue = (uint8_t)((potRaw * 255 + 2047) / 4095);
  ldrValue = (uint8_t)constrain((ldrRaw * 255) / 1050, 0, 255);
}

static void statusTick() {
  unsigned long now = millis();
  if (now - lastStatus < 200) return;
  lastStatus = now;

  bool ble = bleMouse.isConnected();
  uint8_t flags = 0;
  if (!ble) flags |= 0x01;
  if (modeB) flags |= 0x02;
  if (!hostTimeout) flags |= 0x04;
flags |= 0x08;

  uint8_t p[4] = {
    (uint8_t)(ble ? 1 : 0),
    potValue,
    ldrValue,
    flags,
  };
  sendFrame(TYPE_STATUS, p, 4);
}

static void hostTimeoutTick() {
  bool timedOut = (millis() - lastHostFrame > 1500);
  if (timedOut && !hostTimeout) {
    hostTimeout = true;

    if (modeB) clearMouseState(true);
  } else if (!timedOut) {
    hostTimeout = false;
  }
}

static void ledsTick() {
  unsigned long now = millis();
  if (now - lastLeds < 20) return;
  lastLeds = now;

  bool ble = bleMouse.isConnected();

  digitalWrite(PIN_LED_BLUE,  modeB ? LOW : HIGH);
  digitalWrite(PIN_LED_GREEN, ble ? HIGH : LOW);
  digitalWrite(PIN_LED_RED,   (modeB && !ble) ? HIGH : LOW);

  digitalWrite(PIN_LED_AUX, ((now / 500) & 1) ? HIGH : LOW);
}

void setup() {
  Serial.setRxBufferSize(2048);
  Serial.begin(115200);

  Serial.setDebugOutput(false);
  esp_log_level_set("*", ESP_LOG_NONE);

  pinMode(PIN_LED_BLUE, OUTPUT);
  pinMode(PIN_LED_GREEN, OUTPUT);
  pinMode(PIN_LED_RED, OUTPUT);
  pinMode(PIN_LED_AUX, OUTPUT);
  digitalWrite(PIN_LED_BLUE, HIGH);
  digitalWrite(PIN_LED_GREEN, LOW);
  digitalWrite(PIN_LED_RED, LOW);
  digitalWrite(PIN_LED_AUX, LOW);


  buttonsInit();
  analogInit();

  lastHostFrame = millis();
  lastStatus = 0;
  lastAnalog = 0;
  lastButtonsPoll = 0;
  lastLeds = 0;

  bleMouse.begin();
}

void loop() {

  while (Serial.available() > 0) {
    parser.push((uint8_t)Serial.read());
    Frame f;
    while (parser.next(f)) {
      handleFrame(f);
    }
  }

  bleConnectionTick();
  bleMouseTick();

  buttonsPoll();
  analogTick();

  statusTick();
  hostTimeoutTick();
  ledsTick();

  delay(1);
}
