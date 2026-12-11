/*
 * Fjärrkontroll för Android-telefon – Freenove FNK0104S
 * -----------------------------------------------------
 * ESP32-S3 blir ett Bluetooth-tangentbord (BLE HID) för telefonen.
 *  - 5 stora snabbvalsknappar skickar valfri tangentkombination (t.ex. Cmd+P).
 *    Namn, färg och genväg ställs in från webbappen via Bluetooth och sparas i flash.
 *  - Medieraden längst ner skickar riktiga mediatangenter
 *    (föregående, play/paus, nästa, volym ner/upp) som fungerar utan extra app.
 *  - Skärmen släcks efter SCREEN_TIMEOUT_MS. Första tryck väcker bara skärmen.
 *  - Långt tryck (håll i LONG_MS) på snabbknapparna, föregående, play och nästa skickar
 *    "LONG B1", "LONG PLAY" ... till appen; knappen får en vit ram när det långa trycket nås.
 *    Kort tryck skickas när fingret släpps. Volymknapparna skickas direkt som förut.
 *
 * Pinnar (FNK0104S fabrikskoppling):
 *   LCD  SCLK 12, MOSI 11, MISO 13, CS 10, DC 46, backlight 45
 *   Touch FT6336U  SDA 16, SCL 15, RST 18, INT 17, adress 0x38
 */

#include <Arduino.h>
#include <LovyanGFX.hpp>
#include <NimBLEDevice.h>
#include <NimBLEHIDDevice.h>
#include <Preferences.h>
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

class NimBLEServer;
void cfgServiceSetup(NimBLEServer* server);

// ======================= INSTÄLLNINGAR =======================

#define DEVICE_NAME        "ESP32 Fjärrkontroll"
#define SCREEN_TIMEOUT_MS  60000UL   // skärmen släcks efter 60 s utan tryck
#define LONG_MS            600UL     // håll så här länge för långt tryck
#define RELEASE_POLLS      3         // så många avläsningar utan finger innan trycket räknas som släppt
#define BACKLIGHT_LEVEL    200       // 0–255

// Om färgerna ser fel ut (svart bakgrund blir vit -> ändra INVERT,
// rött och blått byter plats -> ändra RGB_ORDER_BGR).
#define PANEL_INVERT       true
#define PANEL_RGB_ORDER    false

// Om touchen hamnar spegelvänt/fel: prova 0, 1, 2 eller 3.
#define TOUCH_OFFSET_ROT   0

// HID-tangentkoder (USB HID Usage Page 0x07)
#define KEY_F6   0x3F
#define KEY_F7   0x40
#define KEY_F8   0x41
#define KEY_F9   0x42
#define KEY_F10  0x43
#define KEY_P    0x13

// Modifierare (bitar i HID-rapportens första byte)
#define MOD_NONE  0x00
#define MOD_CTRL  0x01
#define MOD_SHIFT 0x02
#define MOD_ALT   0x04
#define MOD_CMD   0x08   // vänster Meta/Windows/"Cmd"

// Bluetooth-tjänst för inställningar (webbappen pratar med denna)
#define CFG_SERVICE_UUID "6e7f0001-8a4b-4d2c-9a1e-2b3c4d5e6f70"
#define CFG_CHAR_UUID    "6e7f0002-8a4b-4d2c-9a1e-2b3c4d5e6f70"
#define EVT_CHAR_UUID    "6e7f0003-8a4b-4d2c-9a1e-2b3c4d5e6f70"   // knapphändelser till appen

struct QuickButton {
  char label[17];      // bara A–Z, siffror och vanliga tecken (inte åäö)
  uint8_t r, g, b;     // knappfärg
  uint8_t modifier;    // MOD_NONE, MOD_CMD (Meta/Windows), MOD_CTRL, MOD_ALT, MOD_SHIFT – kan kombineras med |
  uint8_t keycode;     // tangent som skickas till telefonen
};

const QuickButton defaultButtons[5] = {
  {"Storytel", 255, 85,  40, MOD_NONE, KEY_F6},
  {"Spotify",   30, 185, 84, MOD_CMD,  KEY_P},   // Cmd+P = Samsungs musikgenväg
  {"Knapp 3",   50, 110, 220, MOD_NONE, KEY_F8},
  {"Knapp 4",  150,  80, 210, MOD_NONE, KEY_F9},
  {"Knapp 5",   20, 160, 160, MOD_NONE, KEY_F10},
};
QuickButton quickButtons[5];

// Valfria fysiska knappar (koppla mellan GPIO och GND). -1 = används inte.
// Kontrollera på kortets kontaktlist vilka GPIO som är lediga innan du fyller i.
int8_t physicalPins[5] = {-1, -1, -1, -1, -1};

// =============================================================

// ---------- Display ----------
class LGFX : public lgfx::LGFX_Device {
  lgfx::Panel_ST7796 _panel;
  lgfx::Bus_SPI      _bus;
  lgfx::Touch_FT5x06 _touch;
public:
  LGFX() {
    {
      auto cfg = _bus.config();
      cfg.spi_host    = SPI2_HOST;
      cfg.spi_mode    = 0;
      cfg.freq_write  = 40000000;
      cfg.freq_read   = 16000000;
      cfg.spi_3wire   = false;
      cfg.use_lock    = true;
      cfg.dma_channel = SPI_DMA_CH_AUTO;
      cfg.pin_sclk    = 12;
      cfg.pin_mosi    = 11;
      cfg.pin_miso    = 13;
      cfg.pin_dc      = 46;
      _bus.config(cfg);
      _panel.setBus(&_bus);
    }
    {
      auto cfg = _panel.config();
      cfg.pin_cs          = 10;
      cfg.pin_rst         = -1;      // LCD-reset sitter på kortets reset
      cfg.pin_busy        = -1;
      cfg.panel_width     = 320;
      cfg.panel_height    = 480;
      cfg.offset_x        = 0;
      cfg.offset_y        = 0;
      cfg.offset_rotation = 0;
      cfg.readable        = true;
      cfg.invert          = PANEL_INVERT;
      cfg.rgb_order       = PANEL_RGB_ORDER;
      cfg.dlen_16bit      = false;
      cfg.bus_shared      = false;
      _panel.config(cfg);
    }
    {
      auto cfg = _touch.config();
      cfg.x_min           = 0;
      cfg.x_max           = 319;
      cfg.y_min           = 0;
      cfg.y_max           = 479;
      cfg.pin_int         = 17;
      cfg.pin_rst         = 18;
      cfg.bus_shared      = false;
      cfg.offset_rotation = TOUCH_OFFSET_ROT;
      cfg.i2c_port        = 0;
      cfg.i2c_addr        = 0x38;
      cfg.pin_sda         = 16;
      cfg.pin_scl         = 15;
      cfg.freq            = 400000;
      _touch.config(cfg);
      _panel.setTouch(&_touch);
    }
    setPanel(&_panel);
  }
};

static LGFX lcd;

#define PIN_BACKLIGHT 45
#define BL_CHANNEL    0

// ---------- Layout (stående 320x480) ----------
struct Rect { int16_t x, y, w, h; };

static const int16_t SCR_W = 320;
static const int16_t TOP_H = 40;
Rect quickRects[5];
Rect mediaRects[5];

enum MediaKey { M_PREV, M_PLAY, M_NEXT, M_VOLDN, M_VOLUP };
static const uint16_t mediaUsage[5] = {0x00B6, 0x00CD, 0x00B5, 0x00EA, 0x00E9};

#define MOD_HIDDEN 0x80   // "visa ej" från appen: knappen döljs, de andra delar på platsen

bool quickHidden(int i) { return quickButtons[i].modifier & MOD_HIDDEN; }
uint8_t mediaMask = 0x1F;   // vilka mediaknappar som visas (bit 0 = bakåt … bit 4 = volym upp), ställs från appen

void buildLayout() {
  const int16_t margin = 10, gap = 8;
  int m = 0;
  for (int i = 0; i < 5; i++) if (mediaMask & (1 << i)) m++;
  // utan mediaknappar får snabbknapparna hela höjden
  const int16_t area = m ? 5 * 64 + 4 * gap : (int16_t)(480 - (TOP_H + 10) - 8);
  int16_t y = TOP_H + 10;
  int n = 0;
  for (int i = 0; i < 5; i++) if (!quickHidden(i)) n++;
  const int16_t h = n ? (int16_t)((area - (n - 1) * gap) / n) : 0;
  for (int i = 0; i < 5; i++) {
    if (quickHidden(i)) { quickRects[i] = {0, 0, 0, 0}; continue; }
    quickRects[i] = {margin, y, (int16_t)(SCR_W - 2 * margin), h};
    y += h + gap;
  }
  y = TOP_H + 10 + area + gap;
  const int16_t mGap = 6;
  const int16_t mW = m ? (int16_t)((SCR_W - 2 * margin - (m - 1) * mGap) / m) : 0;
  const int16_t mY = y + 2;
  const int16_t mH = 480 - mY - 8;
  int k = 0;
  for (int i = 0; i < 5; i++) {
    if (!(mediaMask & (1 << i))) { mediaRects[i] = {0, 0, 0, 0}; continue; }
    mediaRects[i] = {(int16_t)(margin + k * (mW + mGap)), mY, mW, mH};
    k++;
  }
}

bool hit(const Rect& r, int16_t x, int16_t y) {
  if (r.w == 0) return false;
  return x >= r.x && x < r.x + r.w && y >= r.y && y < r.y + r.h;
}

// ---------- BLE HID ----------
static const uint8_t reportMap[] = {
  // Tangentbord, Report ID 1
  0x05, 0x01, 0x09, 0x06, 0xA1, 0x01, 0x85, 0x01,
  0x05, 0x07, 0x19, 0xE0, 0x29, 0xE7, 0x15, 0x00, 0x25, 0x01,
  0x75, 0x01, 0x95, 0x08, 0x81, 0x02,              // modifierare
  0x95, 0x01, 0x75, 0x08, 0x81, 0x01,              // reserverad byte
  0x95, 0x06, 0x75, 0x08, 0x15, 0x00, 0x25, 0x73,
  0x05, 0x07, 0x19, 0x00, 0x29, 0x73, 0x81, 0x00,  // 6 tangenter
  0xC0,
  // Media (Consumer Control), Report ID 2, en 16-bitars usage
  0x05, 0x0C, 0x09, 0x01, 0xA1, 0x01, 0x85, 0x02,
  0x15, 0x00, 0x26, 0xFF, 0x03, 0x19, 0x00, 0x2A, 0xFF, 0x03,
  0x75, 0x10, 0x95, 0x01, 0x81, 0x00,
  0xC0
};

NimBLEHIDDevice*     hid        = nullptr;
NimBLECharacteristic* kbInput    = nullptr;
NimBLECharacteristic* mediaInput = nullptr;
volatile bool bleConnected = false;
volatile bool statusDirty  = true;

volatile int connCount = 0;

// Telefonen där appen lyssnar äger fjärren. Den får knapptrycken, och då annonserar fjärren inte
// och kopplar ner andra telefoner. Utan app-anslutning annonserar den vidare, så att en telefon som
// bara har anslutit som tangentbord (t.ex. en parkopplad telefon som Android kopplar upp av sig
// själv) inte stänger ute telefonen med appen.
volatile uint16_t appConn = BLE_HS_CONN_HANDLE_NONE;

class ServerCB : public NimBLEServerCallbacks {
  void onConnect(NimBLEServer* s, ble_gap_conn_desc* desc) override {
    if (appConn != BLE_HS_CONN_HANDLE_NONE) { s->disconnect(desc->conn_handle); return; }   // fjärren är redan upptagen
    connCount = s->getConnectedCount();
    bleConnected = true;
    statusDirty  = true;
    NimBLEDevice::startAdvertising();
  }
  void onDisconnect(NimBLEServer* s, ble_gap_conn_desc* desc) override {
    connCount = s->getConnectedCount();
    if (desc->conn_handle == appConn) appConn = BLE_HS_CONN_HANDLE_NONE;
    bleConnected = connCount > 0;
    statusDirty  = true;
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

void bleSetup() {
  NimBLEDevice::init(DEVICE_NAME);
  NimBLEDevice::setPower(ESP_PWR_LVL_P9);
  // Bonding + "Just works" – telefonen kommer ihåg kontrollen
  NimBLEDevice::setSecurityAuth(true, false, true);
  NimBLEDevice::setSecurityIOCap(BLE_HS_IO_NO_INPUT_OUTPUT);

  NimBLEServer* server = NimBLEDevice::createServer();
  server->setCallbacks(new ServerCB());
  server->advertiseOnDisconnect(false);   // ServerCB styr annonseringen (se appConn)

  hid        = new NimBLEHIDDevice(server);
  kbInput    = hid->inputReport(1);
  mediaInput = hid->inputReport(2);

  hid->manufacturer()->setValue(std::string("gbgbatel"));
  hid->pnp(0x02, 0xE502, 0xA111, 0x0210);
  hid->hidInfo(0x00, 0x01);
  hid->reportMap((uint8_t*)reportMap, sizeof(reportMap));
  hid->startServices();
  cfgServiceSetup(server);
  hid->setBatteryLevel(100);

  NimBLEAdvertising* adv = server->getAdvertising();
  adv->setAppearance(0x03C1);  // HID-tangentbord
  adv->addServiceUUID(hid->hidService()->getUUID());
  adv->setScanResponse(true);
  adv->start();
}

void sendKey(uint8_t modifier, uint8_t keycode) {
  if (!bleConnected) return;
  modifier &= 0x7F;                    // 0x80 = "visa ej"-flaggan, inte en tangent
  uint8_t rep[8] = {modifier, 0, 0, 0, 0, 0, 0, 0};
  if (modifier) {                      // tryck ner modifieraren först
    kbInput->setValue(rep, sizeof(rep));
    kbInput->notify();
    delay(20);
  }
  rep[2] = keycode;
  kbInput->setValue(rep, sizeof(rep));
  kbInput->notify();
  delay(40);
  memset(rep, 0, sizeof(rep));
  kbInput->setValue(rep, sizeof(rep));
  kbInput->notify();
}

void sendMedia(uint16_t usage) {
  if (!bleConnected) return;
  uint8_t rep[2] = {(uint8_t)(usage & 0xFF), (uint8_t)(usage >> 8)};
  mediaInput->setValue(rep, sizeof(rep));
  mediaInput->notify();
  delay(30);
  rep[0] = rep[1] = 0;
  mediaInput->setValue(rep, sizeof(rep));
  mediaInput->notify();
}

// ---------- Inställningar (NVS + Bluetooth) ----------
// Format per knapp (en rad):  namn;RRGGBB;modifierare(dec);tangent(hex)
// Kommandon som skrivs till CFG_CHAR:  "SET n;namn;RRGGBB;mod;key"  "TEST n"  "RESET"
Preferences prefs;
std::mutex cfgMutex;
std::vector<std::string> pendingCmds;

std::string buttonLine(const QuickButton& b) {
  char buf[48];
  snprintf(buf, sizeof(buf), "%s;%02X%02X%02X;%u;%02X", b.label, b.r, b.g, b.b, b.modifier, b.keycode);
  return std::string(buf);
}

std::string serializeConfig() {
  std::string out;
  for (int i = 0; i < 5; i++) {
    out += buttonLine(quickButtons[i]);
    if (i < 4) out += "\n";
  }
  out += "\nM;" + std::to_string(mediaMask);
  return out;
}

bool parseButton(const String& line, QuickButton& out) {
  int p1 = line.indexOf(';');
  int p2 = line.indexOf(';', p1 + 1);
  int p3 = line.indexOf(';', p2 + 1);
  if (p1 < 0 || p2 < 0 || p3 < 0) return false;
  String label = line.substring(0, p1);
  String hex   = line.substring(p1 + 1, p2);
  long mod     = line.substring(p2 + 1, p3).toInt();
  long key     = strtol(line.substring(p3 + 1).c_str(), nullptr, 16);
  if (hex.length() != 6 || mod < 0 || mod > 255 || key <= 0 || key > 0xFF) return false;
  long rgb = strtol(hex.c_str(), nullptr, 16);
  QuickButton b;
  memset(&b, 0, sizeof(b));
  strncpy(b.label, label.c_str(), sizeof(b.label) - 1);
  b.r = (rgb >> 16) & 0xFF;
  b.g = (rgb >> 8) & 0xFF;
  b.b = rgb & 0xFF;
  b.modifier = (uint8_t)mod;
  b.keycode  = (uint8_t)key;
  out = b;
  return true;
}

void saveConfig() {
  prefs.putString("cfg", serializeConfig().c_str());
}

void loadConfig() {
  memcpy(quickButtons, defaultButtons, sizeof(quickButtons));
  prefs.begin("remote", false);
  mediaMask = prefs.getUChar("media", 0x1F) & 0x1F;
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

NimBLECharacteristic* evtChar = nullptr;

void cfgServiceSetup(NimBLEServer* server) {
  NimBLEService* svc = server->createService(CFG_SERVICE_UUID);
  NimBLECharacteristic* ch = svc->createCharacteristic(
      CFG_CHAR_UUID, NIMBLE_PROPERTY::READ | NIMBLE_PROPERTY::WRITE);
  ch->setCallbacks(new CfgCB());
  evtChar = svc->createCharacteristic(EVT_CHAR_UUID, NIMBLE_PROPERTY::READ | NIMBLE_PROPERTY::NOTIFY);
  evtChar->setCallbacks(new EvtCB());
  evtChar->setValue(std::string("-"));
  otaServiceSetup(svc, "fnk0104s");
  svc->start();
}

// Skickar en händelse till Android-appen om den lyssnar. Returnerar false annars,
// så att knappen i stället fungerar som tangentbord (reservläge utan app).
bool sendEvent(const char* evt) {
  if (!evtChar || evtChar->getSubscribedCount() == 0) return false;
  evtChar->setValue(std::string(evt));
  evtChar->notify();
  return true;
}

void pressQuick(int i) {
  char evt[8];
  snprintf(evt, sizeof(evt), "B%d", i + 1);
  if (!sendEvent(evt)) sendKey(quickButtons[i].modifier, quickButtons[i].keycode);
}

const char* const MEDIA_EVT[5] = {"PREV", "PLAY", "NEXT", "VOLDN", "VOLUP"};

void pressMedia(int i) {
  if (sendEvent(MEDIA_EVT[i])) return;
  sendMedia(mediaUsage[i]);
}

bool mediaHasLong(int i) { return i == M_PREV || i == M_PLAY || i == M_NEXT; }

// Långt tryck: appen utför knappens andra funktion. Utan appen samma som kort tryck.
void longQuick(int i) {
  char evt[12];
  snprintf(evt, sizeof(evt), "LONG B%d", i + 1);
  if (!sendEvent(evt)) sendKey(quickButtons[i].modifier, quickButtons[i].keycode);
}

void longMedia(int i) {
  char evt[16];
  snprintf(evt, sizeof(evt), "LONG %s", MEDIA_EVT[i]);
  if (!sendEvent(evt)) sendMedia(mediaUsage[i]);
}

// ---------- Rita ----------
uint16_t col(uint8_t r, uint8_t g, uint8_t b) { return lcd.color565(r, g, b); }

uint16_t dim(uint8_t r, uint8_t g, uint8_t b) { return lcd.color565(r / 2, g / 2, b / 2); }

void drawStatus() {
  lcd.fillRect(0, 0, SCR_W, TOP_H, col(25, 25, 30));
  lcd.setFont(&fonts::FreeSansBold9pt7b);
  lcd.setTextDatum(middle_left);
  lcd.setTextColor(TFT_WHITE);
  char title[32];
  snprintf(title, sizeof(title), "Fjarrkontroll v%d", FW_VERSION);
  lcd.drawString(title, 12, TOP_H / 2);

  uint16_t dot = bleConnected ? col(40, 200, 90) : col(240, 160, 30);
  const char* txt = bleConnected ? "Ansluten" : "Soker telefon...";
  lcd.setTextDatum(middle_right);
  lcd.setTextColor(dot);
  lcd.drawString(txt, SCR_W - 30, TOP_H / 2);
  lcd.fillCircle(SCR_W - 16, TOP_H / 2, 6, dot);
}

void drawQuick(int i, bool pressed) {
  const Rect& r = quickRects[i];
  if (r.w == 0) return;                            // dold knapp
  const QuickButton& b = quickButtons[i];
  uint16_t fill = pressed ? dim(b.r, b.g, b.b) : col(b.r, b.g, b.b);
  lcd.fillRoundRect(r.x, r.y, r.w, r.h, 12, fill);
  lcd.setFont(r.h >= 100 ? &fonts::FreeSansBold24pt7b : &fonts::FreeSansBold18pt7b);
  lcd.setTextDatum(middle_center);
  lcd.setTextColor(TFT_WHITE);
  lcd.drawString(b.label, r.x + r.w / 2, r.y + r.h / 2 + 2);
}

void drawMediaIcon(int i, int16_t cx, int16_t cy, uint16_t c) {
  switch (i) {
    case M_PREV:
      lcd.fillRect(cx - 12, cy - 10, 4, 20, c);
      lcd.fillTriangle(cx + 10, cy - 10, cx + 10, cy + 10, cx - 7, cy, c);
      break;
    case M_PLAY:
      lcd.fillTriangle(cx - 12, cy - 11, cx - 12, cy + 11, cx + 3, cy, c);
      lcd.fillRect(cx + 5, cy - 10, 4, 20, c);
      lcd.fillRect(cx + 11, cy - 10, 4, 20, c);
      break;
    case M_NEXT:
      lcd.fillTriangle(cx - 10, cy - 10, cx - 10, cy + 10, cx + 7, cy, c);
      lcd.fillRect(cx + 8, cy - 10, 4, 20, c);
      break;
    case M_VOLDN:
    case M_VOLUP:
      lcd.fillRect(cx - 14, cy - 5, 6, 10, c);
      lcd.fillTriangle(cx - 8, cy - 5, cx - 8, cy + 5, cx - 1, cy, c);
      lcd.fillTriangle(cx - 1, cy - 11, cx - 1, cy + 11, cx - 9, cy, c);
      lcd.fillRect(cx + 4, cy - 1, 11, 3, c);
      if (i == M_VOLUP) lcd.fillRect(cx + 8, cy - 5, 3, 11, c);
      break;
  }
}

void drawMedia(int i, bool pressed) {
  const Rect& r = mediaRects[i];
  if (r.w == 0) return;                            // dold mediaknapp
  lcd.fillRoundRect(r.x, r.y, r.w, r.h, 10, pressed ? col(70, 70, 80) : col(45, 45, 52));
  drawMediaIcon(i, r.x + r.w / 2, r.y + r.h / 2, TFT_WHITE);
}

// Vit ram = långt tryck registrerat
void drawLongMark(const Rect& r, int radius) {
  if (r.w == 0) return;
  for (int k = 0; k < 4; k++) lcd.drawRoundRect(r.x + k, r.y + k, r.w - 2 * k, r.h - 2 * k, radius - k, TFT_WHITE);
}

void drawAll() {
  lcd.fillScreen(TFT_BLACK);
  drawStatus();
  for (int i = 0; i < 5; i++) drawQuick(i, false);
  for (int i = 0; i < 5; i++) drawMedia(i, false);
  statusDirty = false;
}

// ---------- Bakgrundsbelysning ----------
bool screenOn = true;
uint32_t lastActivity = 0;

#if ESP_ARDUINO_VERSION_MAJOR >= 3
void setBacklight(uint8_t level) { ledcWrite(PIN_BACKLIGHT, level); }
#else
void setBacklight(uint8_t level) { ledcWrite(BL_CHANNEL, level); }
#endif

void wake() {
  lastActivity = millis();
  if (!screenOn) {
    setBacklight(BACKLIGHT_LEVEL);
    screenOn = true;
  }
}

// ---------- Setup / loop ----------
bool physPrev[5] = {false, false, false, false, false};

void setup() {
  Serial.begin(115200);

#if ESP_ARDUINO_VERSION_MAJOR >= 3
  ledcAttach(PIN_BACKLIGHT, 20000, 8);
#else
  ledcSetup(BL_CHANNEL, 20000, 8);
  ledcAttachPin(PIN_BACKLIGHT, BL_CHANNEL);
#endif
  setBacklight(BACKLIGHT_LEVEL);

  loadConfig();
  lcd.init();
  lcd.setRotation(0);  // stående
  buildLayout();
  drawAll();

  for (int i = 0; i < 5; i++)
    if (physicalPins[i] >= 0) pinMode(physicalPins[i], INPUT_PULLUP);

  bleSetup();
  lastActivity = millis();
}

int activeQuick = -1, activeMedia = -1;
bool touching = false;
bool swallowTouch = false;
uint32_t touchStart = 0;
bool longDone = false;      // långt tryck redan skickat för det här trycket
int noTouch = 0;            // avläsningar i rad utan finger

void processCommands() {
  std::vector<std::string> cmds;
  {
    std::lock_guard<std::mutex> lock(cfgMutex);
    cmds.swap(pendingCmds);
  }
  for (auto& raw : cmds) {
    String cmd(raw.c_str());
    cmd.trim();
    if (cmd.startsWith("SET ")) {
      int n = cmd.substring(4, 5).toInt() - 1;
      QuickButton b;
      if (n >= 0 && n < 5 && cmd.charAt(5) == ';' && parseButton(cmd.substring(6), b)) {
        { std::lock_guard<std::mutex> lock(cfgMutex); quickButtons[n] = b; }
        saveConfig();
        wake();
        buildLayout();                             // dolda knappar ändrar storleken på de andra
        drawAll();
      }
    } else if (cmd.startsWith("TEST ")) {
      int n = cmd.substring(5).toInt() - 1;
      if (n >= 0 && n < 5) {
        wake();
        drawQuick(n, true);
        sendKey(quickButtons[n].modifier, quickButtons[n].keycode);
        delay(120);
        drawQuick(n, false);
      }
    } else if (cmd.startsWith("MEDIA ")) {
      mediaMask = (uint8_t)(cmd.substring(6).toInt() & 0x1F);
      prefs.putUChar("media", mediaMask);
      wake();
      buildLayout();
      drawAll();
    } else if (cmd == "RESET") {
      { std::lock_guard<std::mutex> lock(cfgMutex); memcpy(quickButtons, defaultButtons, sizeof(quickButtons)); }
      saveConfig();
      wake();
      buildLayout();
      drawAll();
    }
  }
}

void loop() {
  processCommands();
  if (otaRestart) { delay(800); ESP.restart(); }
  static uint32_t otaDrawn = 0;
  if (otaActive && millis() - otaDrawn > 500) {
    otaDrawn = millis();
    wake();
    lcd.fillRect(0, 0, SCR_W, TOP_H, col(25, 25, 30));
    lcd.setFont(&fonts::FreeSansBold9pt7b);
    lcd.setTextDatum(middle_left);
    lcd.setTextColor(TFT_WHITE);
    char t[40];
    snprintf(t, sizeof(t), "Uppdaterar %d %%", otaSize ? (int)(otaDone * 100 / otaSize) : 0);
    lcd.drawString(t, 12, TOP_H / 2);
  }
  static bool wasOta = false;
  if (wasOta && !otaActive) statusDirty = true;   // rita om statusraden efteråt
  wasOta = otaActive;
  if (statusDirty && !otaActive) {
    statusDirty = false;
    drawStatus();
  }

  // --- Touch ---
  int32_t tx, ty;
  bool down = lcd.getTouch(&tx, &ty);

  if (down) noTouch = 0; else if (touching) noTouch++;

  if (down && !touching) {               // nytt tryck
    touching = true;
    touchStart = millis();
    longDone = false;
    if (!screenOn) {                     // första trycket väcker bara skärmen
      wake();
      swallowTouch = true;
    } else {
      wake();
      swallowTouch = false;
      for (int i = 0; i < 5; i++) {
        if (hit(quickRects[i], tx, ty)) {
          activeQuick = i;
          drawQuick(i, true);            // skickas när fingret släpps eller trycket blir långt
        }
        if (hit(mediaRects[i], tx, ty)) {
          activeMedia = i;
          drawMedia(i, true);
          if (!mediaHasLong(i)) pressMedia(i);   // volym direkt
        }
      }
    }
  } else if (down && touching && !longDone && millis() - touchStart >= LONG_MS) {
    if (activeQuick >= 0) {
      longDone = true;
      drawLongMark(quickRects[activeQuick], 12);
      longQuick(activeQuick);
    } else if (activeMedia >= 0 && mediaHasLong(activeMedia)) {
      longDone = true;
      drawLongMark(mediaRects[activeMedia], 10);
      longMedia(activeMedia);
    }
  } else if (!down && touching && noTouch >= RELEASE_POLLS) {   // släppt
    touching = false;
    if (!longDone) {                     // kort tryck
      if (activeQuick >= 0) pressQuick(activeQuick);
      if (activeMedia >= 0 && mediaHasLong(activeMedia)) pressMedia(activeMedia);
    }
    if (activeQuick >= 0) drawQuick(activeQuick, false);
    if (activeMedia >= 0) drawMedia(activeMedia, false);
    activeQuick = activeMedia = -1;
    lastActivity = millis();
  }

  // --- Fysiska knappar ---
  for (int i = 0; i < 5; i++) {
    if (physicalPins[i] < 0) continue;
    bool pressed = digitalRead(physicalPins[i]) == LOW;
    if (pressed && !physPrev[i]) {
      wake();
      pressQuick(i);
      if (screenOn) drawQuick(i, true);
    } else if (!pressed && physPrev[i]) {
      if (screenOn) drawQuick(i, false);
    }
    physPrev[i] = pressed;
  }

  // --- Skärmsläckning ---
  if (screenOn && !touching && millis() - lastActivity > SCREEN_TIMEOUT_MS) {
    setBacklight(0);
    screenOn = false;
  }

  delay(15);
}
