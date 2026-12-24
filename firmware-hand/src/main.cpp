/*
 * Handkontroll för Android – Seeed XIAO ESP32-S3 (utan skärm)
 * -----------------------------------------------------------
 * 10 knappar: 5 appknappar, play/paus, volym -/+, föregående, nästa.
 * Volym -/+ delar stiftet D8 och föregående/nästa delar D9 via en motståndsstege:
 *   D8/D9 --10k-- 3V3,  "minus/föregående" direkt till GND,  "plus/nästa" via 1k till GND.
 * - Är Fjärrkontroll-appen ansluten skickas knapptrycken till den (B1–B5, PLAY),
 *   annars fungerar kontrollen som Bluetooth-tangentbord (reservläge).
 * - Volym skickas till appen (VOLUP/VOLDN), annars som mediatangent. Håll inne för att upprepa.
 * - Långt tryck (håll i LONG_MS) på knapp 1–5, play, föregående och nästa skickar "LONG B1", "LONG PLAY" ...
 *   till appen, som utför knappens andra funktion. Kort tryck skickas när knappen släpps.
 *   Lång vibration när långt tryck har nåtts. Utan appen gör långt tryck samma som kort.
 * - Sover efter SLEEP_AFTER_MS utan tryck. Valfri knapp väcker, och det trycket utförs.
 * - Kort vibration + pip vid tryck, två vibrationer när den har anslutit.
 * - Skickar batterinivå till appen ("BAT 57"), varnar med pip vid lågt batteri.
 *
 * Koppling (alla knappar mellan stift och GND, interna pull-up används):
 *   D0 GPIO1 Knapp 1      D5 GPIO6 Play/paus
 *   D1 GPIO2 Knapp 2      D8 GPIO7 Volym ner
 *   D2 GPIO3 Knapp 3      D9 GPIO8 Volym upp
 *   D3 GPIO4 Knapp 4      D10 GPIO9 Batterimätning (BAT+ -220k- D10 -220k- GND)
 *   D4 GPIO5 Knapp 5      D6 GPIO43 Vibration (gate på N-MOSFET)
 *                         D7 GPIO44 Piezosummer (via 100 ohm)
 */

#include <Arduino.h>
#include <NimBLEDevice.h>
#include <NimBLEHIDDevice.h>
#include <Preferences.h>
#include <driver/rtc_io.h>
#include <driver/gpio.h>
#include <esp_sleep.h>
#include <mutex>
#include <vector>

// ---------- Uppdatering via Bluetooth (OTA) ----------
#include <Update.h>
#ifndef FW_VERSION
#define FW_VERSION 0
#endif
#define OTA_CHAR_UUID "6e7f0004-8a4b-4d2c-9a1e-2b3c4d5e6f70"   // firmwaredata
#define VER_CHAR_UUID "6e7f0005-8a4b-4d2c-9a1e-2b3c4d5e6f70"   // "typ;version"
bool sendEvent(const char* evt);
volatile bool otaActive = false, otaRestart = false;
volatile size_t otaSize = 0, otaDone = 0;

// Kommandon "OTA BEGIN <storlek>", "OTA END", "OTA ABORT". Returnerar true om det var ett OTA-kommando.
bool handleOtaCommand(const std::string& v) {
  if (v.rfind("OTA BEGIN ", 0) == 0) {
    size_t n = strtoul(v.c_str() + 10, nullptr, 10);
    if (otaActive) Update.abort();
    otaDone = 0; otaSize = n;
    otaActive = n > 0 && Update.begin(n);
    sendEvent(otaActive ? "OTA READY" : "OTA FAIL begin");
    return true;
  }
  if (v == "OTA END") {
    bool ok = otaActive && otaDone == otaSize && Update.end(true);
    otaActive = false;
    sendEvent(ok ? "OTA OK" : "OTA FAIL end");
    if (ok) otaRestart = true;
    return true;
  }
  if (v == "OTA ABORT") {
    if (otaActive) Update.abort();
    otaActive = false;
    return true;
  }
  return false;
}

class OtaCB : public NimBLECharacteristicCallbacks {
  void onWrite(NimBLECharacteristic* c) override {
    if (!otaActive) return;
    std::string v = c->getValue();
    if (Update.write((uint8_t*)v.data(), v.size()) != v.size()) {
      Update.abort();
      otaActive = false;
      sendEvent("OTA FAIL write");
      return;
    }
    otaDone += v.size();
  }
};

void otaServiceSetup(NimBLEService* svc, const char* type) {
  NimBLECharacteristic* ota = svc->createCharacteristic(
      OTA_CHAR_UUID, NIMBLE_PROPERTY::WRITE | NIMBLE_PROPERTY::WRITE_NR);
  ota->setCallbacks(new OtaCB());
  NimBLECharacteristic* ver = svc->createCharacteristic(VER_CHAR_UUID, NIMBLE_PROPERTY::READ);
  char buf[32];
  snprintf(buf, sizeof(buf), "%s;%d", type, FW_VERSION);
  ver->setValue(std::string(buf));
}

// ======================= INSTÄLLNINGAR =======================
#define DEVICE_NAME      "ESP32 Fjärrkontroll"
#define SLEEP_AFTER_MS   (10UL * 60UL * 1000UL)  // sov efter 10 min utan tryck
#define APP_WAIT_MS      7000UL                  // väntetid på appen efter väckning
#define LOW_BATTERY_PCT  15
#define VIBRATE          1                       // 0 = av
#define BEEP             1                       // 0 = av
#define LONG_MS          600UL                   // håll inne så här länge för långt tryck

enum BtnId { BTN1, BTN2, BTN3, BTN4, BTN5, BPLAY, BVOLDN, BVOLUP, BPREV, BNEXT, NUM_BTN };
const uint8_t DIGITAL_PIN[6] = {1, 2, 3, 4, 5, 6};   // knapp 1-5 + play
#define PIN_VOL    7      // D8: volym - (direkt) / volym + (via 1,5k)
#define PIN_TRACK  8      // D9: föregående (direkt) / nästa (via 1,5k)
const uint8_t WAKE_PINS[8] = {1, 2, 3, 4, 5, 6, 7, 8};
// Spänningsgränser för stegen (mV): under LOW_MV = direkt, under MID_MV = via 1k (~0,30 V)
#define LOW_MV  150
#define MID_MV  1300

// 0 = ingen, 1 = direktknappen, 2 = knappen via motstånd
int ladderLevel(uint32_t mv) { return mv < LOW_MV ? 1 : mv < MID_MV ? 2 : 0; }
int readLadder(uint8_t pin) {
  // Två avläsningar med kort paus: när en knapp släpps passerar spänningen
  // mellannivån en kort stund, och det ska inte räknas som den andra knappen.
  int a = ladderLevel(analogReadMilliVolts(pin));
  delay(2);
  int b = ladderLevel(analogReadMilliVolts(pin));
  return a == b ? a : 0;
}

bool isDown(int id) {
  if (id < 6) return digitalRead(DIGITAL_PIN[id]) == LOW;
  if (id == BVOLDN) return readLadder(PIN_VOL) == 1;
  if (id == BVOLUP) return readLadder(PIN_VOL) == 2;
  if (id == BPREV) return readLadder(PIN_TRACK) == 1;
  if (id == BNEXT) return readLadder(PIN_TRACK) == 2;
  return false;
}
#define PIN_BATT   9
#define PIN_VIB    43
#define PIN_BUZZ   44

#define CFG_SERVICE_UUID "6e7f0001-8a4b-4d2c-9a1e-2b3c4d5e6f70"
#define CFG_CHAR_UUID    "6e7f0002-8a4b-4d2c-9a1e-2b3c4d5e6f70"
#define EVT_CHAR_UUID    "6e7f0003-8a4b-4d2c-9a1e-2b3c4d5e6f70"

// Reservgenvägar när appen inte är igång (HID-tangent + modifierare)
#define MOD_CMD 0x08
struct QuickButton { char label[17]; uint8_t r, g, b; uint8_t modifier; uint8_t keycode; };
const QuickButton defaultButtons[5] = {
  {"Storytel", 255, 85, 40, 0, 0x3F},
  {"Spotify", 30, 185, 84, MOD_CMD, 0x13},
  {"Knapp 3", 50, 110, 220, 0, 0x41},
  {"Knapp 4", 150, 80, 210, 0, 0x42},
  {"Knapp 5", 20, 160, 160, 0, 0x43},
};
QuickButton quickButtons[5];

const uint16_t USAGE_PLAY = 0x00CD, USAGE_VOLUP = 0x00E9, USAGE_VOLDN = 0x00EA;
const uint16_t USAGE_NEXT = 0x00B5, USAGE_PREV = 0x00B6;
// =============================================================

// ---------- Återkoppling ----------
// Skydd mot urladdat batteri: motorn och radion drar så mycket att spänningen brister (brown-out) och kontrollen startar
// om i en slinga med tokig vibrator. Under NOVIB_MV vibrerar den inte, under CRIT_MV somnar den utan ljud eller vibration.
#define NOVIB_MV 3400
#define CRIT_MV  3300
static bool battNoVib = false;
void goToSleep(bool quiet);   // definieras längre ner
void vibrate(uint16_t ms, bool force = false);   // force = system-vibration (av/på/väckning), går även om vibratorn är avstängd i appen
// Provknappen i appen vibrerar även när batteriskyddet annars stänger av vibratorn (bara över kritisk nivå).
static void vibTest();
static uint32_t lastLoadMs = 0;   // senaste vibration/pip: spänningen hoppar då och får inte tolkas som laddning
bool    vibOn  = true;   // vibrator av/på, ställs från appen
uint8_t vibStr = 100;    // styrka i procent (30–100), PWM på transistorn
uint8_t vibMs  = 35;     // längd på ett kort tryck i ms (10–150). Långt tryck blir 4 gånger så långt.
void vibrate(uint16_t ms, bool force) {
#if VIBRATE
  if ((!vibOn && !force) || battNoVib) return;
  lastLoadMs = millis();
  uint32_t len = (uint32_t)ms * vibMs / 35;
  ledcWrite(PIN_VIB, (uint32_t)255 * vibStr / 100);
  delay(len);
  ledcWrite(PIN_VIB, 0);
  lastLoadMs = millis();
#endif
}
void beep(uint16_t freq, uint16_t ms) {
#if BEEP
  tone(PIN_BUZZ, freq, ms); delay(ms);
#endif
}
static int lastMv = 0;   // sätts av updateCharging (0 = inte mätt än)
static void vibTest() {
  bool saved = battNoVib;
  if (lastMv == 0 || lastMv >= CRIT_MV) battNoVib = false;
  vibrate(35); delay(250); vibrate(140);
  battNoVib = saved;
}
void feedbackPress()     { vibrate(35); }
void feedbackLong()      { vibrate(140); }
void feedbackConnected() { beep(1800, 60); vibrate(80); delay(80); beep(2400, 60); vibrate(80); }
void feedbackLowBatt()   { beep(900, 150); delay(100); beep(700, 250); }

// ---------- Batteri ----------
float batScale = 1.0f;       // kalibrering: sparas i flash, sätts med "BATFULL" från appen när batteriet är fulladdat
int batteryMv() {
  // Delaren (2 x 220k) har hög impedans: första avläsningen efter vila blir för låg. Släng den och ta medianen.
  analogReadMilliVolts(PIN_BATT);
  int v[15];
  for (int i = 0; i < 15; i++) { v[i] = analogReadMilliVolts(PIN_BATT); delayMicroseconds(200); }
  for (int i = 1; i < 15; i++) { int x = v[i], k = i - 1; while (k >= 0 && v[k] > x) { v[k + 1] = v[k]; k--; } v[k + 1] = x; }
  return (int)(v[7] * 2 * batScale);     // spänningsdelare 1:2
}
// LiPo-kurva (mV -> %), ungefärlig urladdning vid låg last
int batteryPercent() {
  static const int mv[]  = {3300, 3500, 3600, 3700, 3800, 3900, 4000, 4100, 4200};
  static const int pct[] = {0,    5,    10,   20,   40,   60,   78,   92,   100};
  int m = batteryMv();
  if (m <= mv[0]) return 0;
  for (int i = 1; i < 9; i++) if (m <= mv[i]) return pct[i - 1] + (pct[i] - pct[i - 1]) * (m - mv[i - 1]) / (mv[i] - mv[i - 1]);
  return 100;
}

// Laddning kan inte läsas direkt från laddkretsen. Två sätt kombineras:
// 1) USB mot dator/hubb syns som USB-ström (SOF) -> alltid "laddar".
// 2) Nätadapter ger ingen USB-signal: då avgör ett steg i batterispänningen (laddström höjer den,
//    urkoppling sänker den). Förra värdet och läget sparas över djupsömn, så en laddare som
//    kopplats in medan kontrollen sov upptäcks vid nästa väckning.
RTC_DATA_ATTR int mvRtc = 0;
RTC_DATA_ATTR bool chgRtc = false;
#define CHG_STEP_MV 25
static bool charging = false;
static bool chgInit = false;
static bool usbWas = false;
static uint32_t lastChgCheck = 0;
void updateCharging(uint32_t now) {
  if (lastChgCheck != 0 && now - lastChgCheck < 10000) return;
  int mv = batteryMv();
  if (!chgInit) { chgInit = true; charging = chgRtc; if (lastMv == 0) lastMv = mvRtc; }
  bool usb = HWCDC::isPlugged();
  if (usb) charging = true;
  else if (usbWas) charging = false;           // USB drogs ur
  else if (lastMv != 0 && (lastLoadMs == 0 || now - lastLoadMs > 15000)) {
    if (mv - lastMv >= CHG_STEP_MV) charging = true;
    else if (lastMv - mv >= CHG_STEP_MV) charging = false;
  }
  usbWas = usb;
  mvRtc = mv; chgRtc = charging;
  lastMv = mv; lastChgCheck = now ? now : 1;
  // Batteriskydd (mv under 1000 = inget batteri inkopplat, t.ex. bara USB)
  static uint8_t critHits = 0;
  if (mv > 1000) {
    battNoVib = mv < NOVIB_MV && !charging;
    if (mv < CRIT_MV && !charging) { if (++critHits >= 2) { beep(600, 250); goToSleep(true); } }
    else critHits = 0;
  }
}

// ---------- BLE HID ----------
static const uint8_t reportMap[] = {
  0x05, 0x01, 0x09, 0x06, 0xA1, 0x01, 0x85, 0x01,
  0x05, 0x07, 0x19, 0xE0, 0x29, 0xE7, 0x15, 0x00, 0x25, 0x01,
  0x75, 0x01, 0x95, 0x08, 0x81, 0x02,
  0x95, 0x01, 0x75, 0x08, 0x81, 0x01,
  0x95, 0x06, 0x75, 0x08, 0x15, 0x00, 0x25, 0x73,
  0x05, 0x07, 0x19, 0x00, 0x29, 0x73, 0x81, 0x00,
  0xC0,
  0x05, 0x0C, 0x09, 0x01, 0xA1, 0x01, 0x85, 0x02,
  0x15, 0x00, 0x26, 0xFF, 0x03, 0x19, 0x00, 0x2A, 0xFF, 0x03,
  0x75, 0x10, 0x95, 0x01, 0x81, 0x00,
  0xC0
};

NimBLEHIDDevice* hid = nullptr;
NimBLECharacteristic* kbInput = nullptr;
NimBLECharacteristic* mediaInput = nullptr;
NimBLECharacteristic* evtChar = nullptr;
volatile int connCount = 0;
volatile bool justConnected = false;

// Telefonen där appen lyssnar äger fjärren. Den får knapptrycken, och då annonserar fjärren inte
// och kopplar ner andra telefoner. Utan app-anslutning annonserar den vidare, så att en telefon som
// bara har anslutit som tangentbord (t.ex. en parkopplad telefon som Android kopplar upp av sig
// själv) inte stänger ute telefonen med appen.
volatile uint16_t appConn = BLE_HS_CONN_HANDLE_NONE;

class ServerCB : public NimBLEServerCallbacks {
  void onConnect(NimBLEServer* s, ble_gap_conn_desc* desc) override {
    if (appConn != BLE_HS_CONN_HANDLE_NONE) { s->disconnect(desc->conn_handle); return; }   // fjärren är redan upptagen
    connCount = s->getConnectedCount();
    justConnected = true;
    NimBLEDevice::startAdvertising();
  }
  void onDisconnect(NimBLEServer* s, ble_gap_conn_desc* desc) override {
    connCount = s->getConnectedCount();
    if (desc->conn_handle == appConn) appConn = BLE_HS_CONN_HANDLE_NONE;
    if (appConn == BLE_HS_CONN_HANDLE_NONE) NimBLEDevice::startAdvertising();
  }
};

class EvtCB : public NimBLECharacteristicCallbacks {
  void onSubscribe(NimBLECharacteristic* c, ble_gap_conn_desc* desc, uint16_t subValue) override {
    NimBLEServer* s = NimBLEDevice::getServer();
    if (subValue == 0) {                                   // appen slutade lyssna
      if (desc->conn_handle == appConn) { appConn = BLE_HS_CONN_HANDLE_NONE; NimBLEDevice::startAdvertising(); }
      return;
    }
    if (appConn != BLE_HS_CONN_HANDLE_NONE && appConn != desc->conn_handle) { s->disconnect(desc->conn_handle); return; }
    appConn = desc->conn_handle;
    NimBLEDevice::stopAdvertising();
    for (uint16_t h : s->getPeerDevices()) if (h != appConn) s->disconnect(h);
  }
};

void sendKey(uint8_t modifier, uint8_t keycode) {
  if (connCount == 0) return;
  uint8_t rep[8] = {modifier, 0, 0, 0, 0, 0, 0, 0};
  if (modifier) { kbInput->setValue(rep, 8); kbInput->notify(); delay(20); }
  rep[2] = keycode;
  kbInput->setValue(rep, 8); kbInput->notify(); delay(40);
  memset(rep, 0, 8);
  kbInput->setValue(rep, 8); kbInput->notify();
}

void sendMedia(uint16_t usage) {
  if (connCount == 0) return;
  uint8_t rep[2] = {(uint8_t)(usage & 0xFF), (uint8_t)(usage >> 8)};
  mediaInput->setValue(rep, 2); mediaInput->notify(); delay(30);
  rep[0] = rep[1] = 0;
  mediaInput->setValue(rep, 2); mediaInput->notify();
}

bool appListening() { return evtChar && evtChar->getSubscribedCount() > 0; }

bool sendEvent(const char* evt) {
  if (!appListening()) return false;
  evtChar->setValue(std::string(evt));
  evtChar->notify();
  return true;
}

// ---------- Inställningar (samma protokoll som skärmversionen) ----------
Preferences prefs;
std::mutex cfgMutex;
std::vector<std::string> pendingCmds;

uint8_t mediaMask = 0x1F;   // vilka mediaknappar som är på (bit 0 föregående, 1 play, 2 nästa, 3 volym ner, 4 volym upp), ställs från appen
std::string serializeConfig() {
  std::string out;
  char buf[48];
  for (int i = 0; i < 5; i++) {
    const QuickButton& b = quickButtons[i];
    snprintf(buf, sizeof(buf), "%s;%02X%02X%02X;%u;%02X", b.label, b.r, b.g, b.b, b.modifier, b.keycode);
    out += buf;
    if (i < 4) out += "\n";
  }
  out += "\nM;" + std::to_string(mediaMask);
  out += "\nV;" + std::to_string(vibOn ? 1 : 0) + ";" + std::to_string(vibStr) + ";" + std::to_string(vibMs);
  return out;
}

bool parseButton(const String& line, QuickButton& out) {
  int p1 = line.indexOf(';'), p2 = line.indexOf(';', p1 + 1), p3 = line.indexOf(';', p2 + 1);
  if (p1 < 0 || p2 < 0 || p3 < 0) return false;
  String hex = line.substring(p1 + 1, p2);
  long mod = line.substring(p2 + 1, p3).toInt();
  long key = strtol(line.substring(p3 + 1).c_str(), nullptr, 16);
  if (hex.length() != 6 || mod < 0 || mod > 255 || key <= 0 || key > 0xFF) return false;
  long rgb = strtol(hex.c_str(), nullptr, 16);
  QuickButton b;
  memset(&b, 0, sizeof(b));
  strncpy(b.label, line.substring(0, p1).c_str(), sizeof(b.label) - 1);
  b.r = (rgb >> 16) & 0xFF; b.g = (rgb >> 8) & 0xFF; b.b = rgb & 0xFF;
  b.modifier = (uint8_t)mod; b.keycode = (uint8_t)key;
  out = b;
  return true;
}

void saveConfig() { prefs.putString("cfg", serializeConfig().c_str()); }

void loadConfig() {
  memcpy(quickButtons, defaultButtons, sizeof(quickButtons));
  prefs.begin("remote", false);
  mediaMask = prefs.getUChar("media", 0x1F) & 0x1F;
  batScale = prefs.getFloat("batscale", 1.0f);
  vibOn  = prefs.getUChar("vib", 1) != 0;
  vibStr = constrain(prefs.getUChar("vibstr", 100), 30, 100);
  vibMs  = constrain(prefs.getUChar("vibms", 35), 10, 150);
  String cfg = prefs.getString("cfg", "");
  int start = 0;
  for (int i = 0; i < 5 && start < (int)cfg.length(); i++) {
    int nl = cfg.indexOf('\n', start);
    if (nl < 0) nl = cfg.length();
    QuickButton b;
    if (parseButton(cfg.substring(start, nl), b)) quickButtons[i] = b;
    start = nl + 1;
  }
}

class CfgCB : public NimBLECharacteristicCallbacks {
  void onRead(NimBLECharacteristic* c) override {
    std::lock_guard<std::mutex> lock(cfgMutex);
    c->setValue(serializeConfig());
  }
  void onWrite(NimBLECharacteristic* c) override {
    std::string v = c->getValue();
    if (handleOtaCommand(v)) return;
    std::lock_guard<std::mutex> lock(cfgMutex);
    pendingCmds.push_back(v);
  }
};

void bleSetup() {
  NimBLEDevice::init(DEVICE_NAME);
  NimBLEDevice::setPower(ESP_PWR_LVL_P9);
  NimBLEDevice::setSecurityAuth(true, false, true);
  NimBLEDevice::setSecurityIOCap(BLE_HS_IO_NO_INPUT_OUTPUT);

  NimBLEServer* server = NimBLEDevice::createServer();
  server->setCallbacks(new ServerCB());
  server->advertiseOnDisconnect(false);   // ServerCB styr annonseringen (se appConn)

  hid = new NimBLEHIDDevice(server);
  kbInput = hid->inputReport(1);
  mediaInput = hid->inputReport(2);
  hid->manufacturer()->setValue(std::string("gbgbatel"));
  hid->pnp(0x02, 0xE502, 0xA111, 0x0210);
  hid->hidInfo(0x00, 0x01);
  hid->reportMap((uint8_t*)reportMap, sizeof(reportMap));
  hid->startServices();
  hid->setBatteryLevel(batteryPercent());

  NimBLEService* svc = server->createService(CFG_SERVICE_UUID);
  NimBLECharacteristic* cfg = svc->createCharacteristic(CFG_CHAR_UUID, NIMBLE_PROPERTY::READ | NIMBLE_PROPERTY::WRITE);
  cfg->setCallbacks(new CfgCB());
  evtChar = svc->createCharacteristic(EVT_CHAR_UUID, NIMBLE_PROPERTY::READ | NIMBLE_PROPERTY::NOTIFY);
  evtChar->setCallbacks(new EvtCB());
  evtChar->setValue(std::string("-"));
  otaServiceSetup(svc, "xiao");
  svc->start();

  NimBLEAdvertising* adv = server->getAdvertising();
  adv->setAppearance(0x03C1);
  adv->addServiceUUID(hid->hidService()->getUUID());
  adv->setScanResponse(true);
  adv->start();
}

// ---------- Knapptryck ----------
// Är knappen påslagen? Mediaknappar kan stängas av från appen.
bool btnEnabled(int id) {
  int bit = -1;
  if (id == BPREV || id == 101) bit = 0;
  else if (id == BPLAY) bit = 1;
  else if (id == BNEXT || id == 100) bit = 2;
  else if (id == BVOLDN) bit = 3;
  else if (id == BVOLUP) bit = 4;
  return bit < 0 || (mediaMask & (1 << bit));
}

void doPress(int id) {
  if (!btnEnabled(id)) return;
  if (id <= BTN5) {
    char evt[4];
    snprintf(evt, sizeof(evt), "B%d", id + 1);
    if (!sendEvent(evt)) sendKey(quickButtons[id].modifier, quickButtons[id].keycode);
  } else if (id == BPLAY) {
    if (!sendEvent("PLAY")) sendMedia(USAGE_PLAY);
  } else if (id == 100 || id == BNEXT) {          // nästa
    if (!sendEvent("NEXT")) sendMedia(USAGE_NEXT);
  } else if (id == 101 || id == BPREV) {          // föregående
    if (!sendEvent("PREV")) sendMedia(USAGE_PREV);
  } else if (id == BVOLDN) {
    if (!sendEvent("VOLDN")) sendMedia(USAGE_VOLDN);
  } else if (id == BVOLUP) {
    if (!sendEvent("VOLUP")) sendMedia(USAGE_VOLUP);
  }
}

const char* const BTN_NAME[NUM_BTN] = {"B1", "B2", "B3", "B4", "B5", "PLAY", "VOLDN", "VOLUP", "PREV", "NEXT"};
bool hasLong(int id) { return id != BVOLDN && id != BVOLUP; }   // volym: håll inne = upprepa

void doLong(int id) {
  if (!btnEnabled(id)) return;
  char evt[16];
  snprintf(evt, sizeof(evt), "LONG %s", BTN_NAME[id]);
  if (!sendEvent(evt)) doPress(id);    // utan appen: samma som kort tryck
}

void processCommands() {
  std::vector<std::string> cmds;
  { std::lock_guard<std::mutex> lock(cfgMutex); cmds.swap(pendingCmds); }
  for (auto& raw : cmds) {
    String cmd(raw.c_str());
    cmd.trim();
    if (cmd.startsWith("SET ")) {
      int n = cmd.substring(4, 5).toInt() - 1;
      QuickButton b;
      if (n >= 0 && n < 5 && cmd.charAt(5) == ';' && parseButton(cmd.substring(6), b)) {
        { std::lock_guard<std::mutex> lock(cfgMutex); quickButtons[n] = b; }
        saveConfig();
      }
    } else if (cmd.startsWith("TEST ")) {
      int n = cmd.substring(5).toInt() - 1;
      if (n >= 0 && n < 5) { feedbackPress(); sendKey(quickButtons[n].modifier, quickButtons[n].keycode); }
    } else if (cmd.startsWith("MEDIA ")) {
      mediaMask = (uint8_t)(cmd.substring(6).toInt() & 0x1F);
      prefs.putUChar("media", mediaMask);
      feedbackPress();
    } else if (cmd.startsWith("VIB ")) {      // VIB <på 0/1> <styrka 30-100> <längd 10-150>
      int a = cmd.indexOf(' '), b = cmd.indexOf(' ', a + 1), c = cmd.indexOf(' ', b + 1);
      if (b > 0 && c > 0) {
        vibOn  = cmd.substring(a + 1, b).toInt() != 0;
        vibStr = constrain(cmd.substring(b + 1, c).toInt(), 30, 100);
        vibMs  = constrain(cmd.substring(c + 1).toInt(), 10, 150);
        prefs.putUChar("vib", vibOn ? 1 : 0); prefs.putUChar("vibstr", vibStr); prefs.putUChar("vibms", vibMs);
        saveConfig();
        vibTest();   // prova: kort och långt
      }
    } else if (cmd == "VIBTEST") {
      vibTest();
    } else if (cmd == "BATFULL") {          // batteriet är fulladdat (4,20 V): kalibrera mätningen
      batScale = 1.0f;
      int raw = batteryMv();
      if (raw > 2500) { batScale = 4200.0f / raw; prefs.putFloat("batscale", batScale); }
      feedbackPress();
    } else if (cmd == "BATRESET") {
      batScale = 1.0f; prefs.putFloat("batscale", 1.0f);
      feedbackPress();
    } else if (cmd == "RESET") {
      { std::lock_guard<std::mutex> lock(cfgMutex); memcpy(quickButtons, defaultButtons, sizeof(quickButtons)); }
      saveConfig();
    }
  }
}

// ---------- Sömn ----------
RTC_DATA_ATTR bool manualOff = false;   // avstängd med knapparna: väcks bara av ett långt tryck
void goToSleep(bool quiet = false) {
  if (!quiet) { beep(1200, 40); delay(40); beep(800, 60); }
  uint64_t mask = 0;
  for (int i = 0; i < 8; i++) {
    gpio_num_t g = (gpio_num_t)WAKE_PINS[i];
    mask |= (1ULL << WAKE_PINS[i]);
    rtc_gpio_init(g);
    rtc_gpio_set_direction(g, RTC_GPIO_MODE_INPUT_ONLY);
    rtc_gpio_pullup_en(g);
    rtc_gpio_pulldown_dis(g);
  }
  // Håll vibratorns transistor (Q1) avstängd under sömnen – annars svävar benet och motorn kan gå
  ledcWrite(PIN_VIB, 0); ledcDetach(PIN_VIB);
  pinMode(PIN_VIB, OUTPUT); digitalWrite(PIN_VIB, LOW);
  gpio_hold_en((gpio_num_t)PIN_VIB);
  gpio_deep_sleep_hold_en();
  esp_sleep_pd_config(ESP_PD_DOMAIN_RTC_PERIPH, ESP_PD_OPTION_ON);
  esp_sleep_enable_ext1_wakeup(mask, ESP_EXT1_WAKEUP_ANY_LOW);
  esp_deep_sleep_start();
}

// ---------- Setup / loop ----------
bool pressed[NUM_BTN];
uint32_t pressedAt[NUM_BTN];
uint32_t lastRepeat[NUM_BTN];
bool longDone[NUM_BTN];     // långt tryck redan utfört för det här trycket
bool ignorePress[NUM_BTN];  // trycktes när ingen telefon var ansluten
uint32_t lastActivity = 0;
int pendingWake = -1;       // knapp som väckte kontrollen
bool wakeDecided = true;    // vet vi om väckningstrycket var kort eller långt?
bool wakeLong = false;
uint32_t wakeAt = 0;
bool greeted = false;

void setup() {
  Serial.begin(115200);
  gpio_hold_dis((gpio_num_t)PIN_VIB);          // släpp sömnlåset så vibratorn kan användas igen
  gpio_deep_sleep_hold_dis();
  ledcAttach(PIN_VIB, 2000, 8); ledcWrite(PIN_VIB, 0);
  loadConfig();                                // vibrationsinställningarna behövs redan vid väckning
  pinMode(PIN_BUZZ, OUTPUT);
  analogReadResolution(12);

  // Batteriskydd direkt vid start: är batteriet nästan tomt, eller startade vi om på grund av spänningsfall, gör vi
  // ingenting (ingen vibration, ingen radio) utan somnar igen. Då bryts omstartsslingan och batteriet skonas.
  {
    int mv0 = batteryMv();
    bool brown = esp_reset_reason() == ESP_RST_BROWNOUT;
    if (mv0 > 1000 && (mv0 < CRIT_MV || (brown && mv0 < NOVIB_MV + 100))) goToSleep(true);
    battNoVib = mv0 > 1000 && mv0 < NOVIB_MV;
  }

  // Vilken knapp väckte oss?
  if (esp_sleep_get_wakeup_cause() == ESP_SLEEP_WAKEUP_EXT1) {
    uint64_t st = esp_sleep_get_ext1_wakeup_status();
    for (int i = 0; i < 6; i++)
      if (st & (1ULL << DIGITAL_PIN[i])) { pendingWake = i; break; }
    if (pendingWake < 0 && (st & (1ULL << PIN_VOL) || st & (1ULL << PIN_TRACK))) {
      rtc_gpio_deinit((gpio_num_t)PIN_VOL);
      rtc_gpio_deinit((gpio_num_t)PIN_TRACK);
      analogReadResolution(12);
      if (st & (1ULL << PIN_VOL)) { int r = readLadder(PIN_VOL); pendingWake = r == 1 ? BVOLDN : r == 2 ? BVOLUP : -1; }
      else { int r = readLadder(PIN_TRACK); pendingWake = r == 1 ? BPREV : r == 2 ? BNEXT : -1; }
    }
  }
  for (int i = 0; i < 8; i++) rtc_gpio_deinit((gpio_num_t)WAKE_PINS[i]);
  for (int i = 0; i < 6; i++) pinMode(DIGITAL_PIN[i], INPUT_PULLUP);
  pinMode(PIN_VOL, INPUT);      // extern pull-up 10k
  pinMode(PIN_TRACK, INPUT);
  for (int i = 0; i < NUM_BTN; i++) {
    pressed[i] = (pendingWake == i);   // trycket som väckte räknas som redan nedtryckt
    pressedAt[i] = lastRepeat[i] = millis();
    longDone[i] = ignorePress[i] = false;
  }
  // Avstängd med knapparna (B1+B5): kräver att knappen hålls inne 1,5 s, annars somnar den om direkt
  if (manualOff && esp_sleep_get_wakeup_cause() == ESP_SLEEP_WAKEUP_EXT1) {
    uint32_t t0 = millis();
    bool held = true;
    while (millis() - t0 < 1500) {
      bool any = false;
      for (int i = 0; i < NUM_BTN; i++) any |= isDown(i);
      if (!any) { held = false; break; }
      delay(20);
    }
    if (!held) goToSleep(true);
    manualOff = false;
    for (int i = 0; i < NUM_BTN; i++) if (isDown(i)) { pressed[i] = true; ignorePress[i] = longDone[i] = true; }
    pendingWake = -1;
    vibrate(120, true); beep(1800, 60); delay(60); beep(2400, 60);
  }
  // Väckningstrycket ska bara väcka, inte utföra knappens funktion: ignorera knappen tills den släpps
  if (pendingWake >= 0) vibrate(35, true);   // väckning: alltid en kort vibration
  for (int i = 0; i < NUM_BTN; i++)
    if (i == pendingWake || isDown(i)) { pressed[i] = true; ignorePress[i] = longDone[i] = true; }
  pendingWake = -1;
  wakeDecided = true;

  bleSetup();
  wakeAt = lastActivity = millis();
}

void loop() {
  processCommands();
  uint32_t now = millis();
  if (otaRestart) { vibrate(150); delay(600); ESP.restart(); }
  if (otaActive) lastActivity = now;   // sov inte mitt i en uppdatering

  // Ny anslutning: säg hej och skicka batterinivå
  if (justConnected) {
    justConnected = false;
    greeted = false;
  }
  if (connCount > 0 && !greeted && (appListening() || now - wakeAt > 1500)) {
    greeted = true;
    feedbackConnected();
    int pct = batteryPercent();
    hid->setBatteryLevel(pct);
    if (pct <= LOW_BATTERY_PCT) feedbackLowBatt();
  }

  // Appen har just börjat lyssna: skicka batterinivån
  static bool wasListening = false;
  bool listening = appListening();
  updateCharging(now);
  static uint32_t lastBatSent = 0;
  if (listening && (!wasListening || now - lastBatSent > 20000)) {
    char evt[16];
    snprintf(evt, sizeof(evt), charging ? "BAT %d C" : "BAT %d", batteryPercent());
    sendEvent(evt);
    lastBatSent = now;
  }
  wasListening = listening;

  // Utför knapptrycket som väckte kontrollen när appen (eller telefonen) är redo
  if (pendingWake >= 0 && wakeDecided) {
    bool ready = appListening() || (connCount > 0 && now - wakeAt > APP_WAIT_MS);
    if (ready) {
      delay(150);
      if (wakeLong) doLong(pendingWake); else doPress(pendingWake);
      pendingWake = -1;
    }
    else if (now - wakeAt > 20000) pendingWake = -1;   // ingen telefon i närheten
  }

  // Läs knapparna
  for (int i = 0; i < NUM_BTN; i++) {
    bool down = isDown(i);
    if (down && !pressed[i] && now - pressedAt[i] > 40) {
      pressed[i] = true;
      pressedAt[i] = lastRepeat[i] = now;
      lastActivity = now;
      longDone[i] = false;
      if (btnEnabled(i)) feedbackPress();
      ignorePress[i] = connCount == 0;
      if (ignorePress[i]) beep(500, 120);          // inte ansluten än
      else if (!hasLong(i)) doPress(i);            // volym direkt; övriga när de släpps eller blir långa
    } else if (!down && pressed[i] && now - pressedAt[i] > 40) {
      pressed[i] = false;
      bool shortPress = hasLong(i) && !longDone[i] && !ignorePress[i];
      pressedAt[i] = now;
      lastActivity = now;
      if (i == pendingWake && !wakeDecided) wakeDecided = true;   // väckningstrycket var kort
      else if (shortPress) doPress(i);
    } else if (down && pressed[i] && !hasLong(i) && !ignorePress[i]) {
      // håll inne volym = upprepa
      if (now - pressedAt[i] > 500 && now - lastRepeat[i] > 180) {
        lastRepeat[i] = now;
        lastActivity = now;
        doPress(i);
      }
    } else if (down && pressed[i] && !longDone[i] && now - pressedAt[i] >= LONG_MS) {
      longDone[i] = true;
      lastActivity = now;
      if (i == pendingWake && !wakeDecided) { vibrate(140, true); wakeDecided = true; wakeLong = true; }
      else if (!ignorePress[i]) { feedbackLong(); doLong(i); }
    }
  }


  // Stäng av: håll B1 och B5 samtidigt i 1,5 s (inga extra knappar behövs)
  static uint32_t chordAt = 0;
  if (pressed[BTN1] && pressed[BTN5]) {
    if (chordAt == 0) {
      chordAt = now;
      for (int k : {BTN1, BTN5}) { ignorePress[k] = true; longDone[k] = true; }   // inga knappfunktioner under kombinationen
    }
    lastActivity = now;
    if (now - chordAt >= 1500) {
      manualOff = true;
      vibrate(200, true);
      for (uint32_t t = millis(); millis() - t < 5000;) {      // vänta tills knapparna släppts, annars väcks den direkt
        bool any = false;
        for (int k = 0; k < NUM_BTN; k++) any |= isDown(k);
        if (!any) break;
        delay(20);
      }
      delay(100);
      goToSleep();
    }
  } else chordAt = 0;

  // Sov när ingen knapp är nedtryckt och det har varit tyst länge
  bool anyDown = false;
  for (int i = 0; i < NUM_BTN; i++) anyDown |= pressed[i];
  if (!anyDown && pendingWake < 0 && now - lastActivity > SLEEP_AFTER_MS) goToSleep();

  delay(10);
}
