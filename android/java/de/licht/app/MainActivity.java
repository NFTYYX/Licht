package de.licht.app;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.bluetooth.*;
import android.bluetooth.le.*;
import android.content.*;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.*;
import android.view.WindowManager;
import android.webkit.*;
import android.widget.ArrayAdapter;
import java.io.InputStream;
import java.util.*;
import org.json.*;

/** Zeigt die Oberfläche aus den App-Dateien und stellt ihr das Bluetooth des Handys bereit. */
@SuppressWarnings({"deprecation", "MissingPermission"})
public class MainActivity extends Activity {
  static final String HOST = "appassets.androidplatform.net";
  static final UUID CCCD = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb");
  final Handler h = new Handler(Looper.getMainLooper());
  final Map<String, Conn> conns = new HashMap<>();
  WebView web;
  ValueCallback<Uri[]> files;
  PermissionRequest mic;
  Runnable granted, refused;
  Runnable stopScan;

  @Override protected void onCreate(Bundle b) {
    super.onCreate(b);
    web = new WebView(this);
    web.setBackgroundColor(0xFF0F1012);
    setContentView(web);
    WebSettings s = web.getSettings();
    s.setJavaScriptEnabled(true);
    s.setDomStorageEnabled(true);
    s.setAllowFileAccess(false);
    s.setAllowContentAccess(false);
    s.setTextZoom(100);
    web.addJavascriptInterface(new Bridge(), "Native");
    web.setWebViewClient(new WebViewClient() {
      @Override public WebResourceResponse shouldInterceptRequest(WebView v, WebResourceRequest r) {
        Uri u = r.getUrl();
        if (!HOST.equals(u.getHost())) return null;
        String p = u.getPath() == null || u.getPath().equals("/") ? "index.html" : u.getPath().substring(1);
        try {
          InputStream in = getAssets().open(p);
          String t = p.endsWith(".js") ? "text/javascript" : p.endsWith(".png") ? "image/png" : "text/html";
          return new WebResourceResponse(t, p.endsWith(".png") ? null : "utf-8", in);
        } catch (Exception e) {
          return new WebResourceResponse("text/plain", "utf-8", 404, "Not Found", new HashMap<>(), new java.io.ByteArrayInputStream(new byte[0]));
        }
      }
      @Override public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest r) {
        if (HOST.equals(r.getUrl().getHost())) return false;
        try { startActivity(new Intent(Intent.ACTION_VIEW, r.getUrl())); } catch (Exception e) { }
        return true;
      }
    });
    web.setWebChromeClient(new WebChromeClient() {
      @Override public void onPermissionRequest(PermissionRequest r) {
        boolean audio = HOST.equals(r.getOrigin().getHost()) && Arrays.asList(r.getResources()).contains(PermissionRequest.RESOURCE_AUDIO_CAPTURE);
        if (!audio) { r.deny(); return; }
        if (has(Manifest.permission.RECORD_AUDIO)) { r.grant(new String[]{PermissionRequest.RESOURCE_AUDIO_CAPTURE}); return; }
        mic = r;
        requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, 2);
      }
      @Override public boolean onShowFileChooser(WebView v, ValueCallback<Uri[]> cb, FileChooserParams p) {
        if (files != null) files.onReceiveValue(null);
        files = cb;
        try { startActivityForResult(new Intent(Intent.ACTION_GET_CONTENT).addCategory(Intent.CATEGORY_OPENABLE).setType("image/*"), 3); }
        catch (Exception e) { files = null; return false; }
        return true;
      }
    });
    web.loadUrl("https://" + HOST + "/");
  }

  @Override protected void onDestroy() {
    if (stopScan != null) stopScan.run();
    for (Conn c : new ArrayList<>(conns.values())) c.close();
    web.destroy();
    super.onDestroy();
  }

  boolean has(String p) { return checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED; }

  @Override public void onRequestPermissionsResult(int code, String[] p, int[] r) {
    boolean ok = r.length > 0;
    for (int x : r) ok &= x == PackageManager.PERMISSION_GRANTED;
    if (code == 2 && mic != null) { if (ok) mic.grant(new String[]{PermissionRequest.RESOURCE_AUDIO_CAPTURE}); else mic.deny(); mic = null; }
    if (code == 1) { Runnable g = granted, n = refused; granted = refused = null; if (ok) { if (g != null) g.run(); } else if (n != null) n.run(); }
  }

  @Override protected void onActivityResult(int code, int res, Intent d) {
    if (code == 3 && files != null) { files.onReceiveValue(res == RESULT_OK && d != null && d.getData() != null ? new Uri[]{d.getData()} : null); files = null; }
    if (code == 4) { Runnable g = granted, n = refused; granted = refused = null; if (res == RESULT_OK) { if (g != null) g.run(); } else if (n != null) n.run(); }
  }

  BluetoothAdapter adapter() { return ((BluetoothManager) getSystemService(BLUETOOTH_SERVICE)).getAdapter(); }

  /** Fragt erst die Berechtigung ab, schaltet dann bei Bedarf Bluetooth ein und macht erst danach weiter. */
  void ready(int id, Runnable go) {
    String[] need = Build.VERSION.SDK_INT >= 31 ? new String[]{Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT} : new String[]{Manifest.permission.ACCESS_FINE_LOCATION};
    boolean ok = true;
    for (String p : need) ok &= has(p);
    if (!ok) {
      granted = () -> ready(id, go);
      refused = () -> fail(id, "NotAllowedError", "Bluetooth ist nicht erlaubt. Erlaube „Geräte in der Nähe“ in den App-Einstellungen.");
      requestPermissions(need, 1);
      return;
    }
    if (adapter() == null) { fail(id, "NotSupportedError", "Dieses Gerät hat kein Bluetooth."); return; }
    if (!adapter().isEnabled()) {
      granted = go;
      refused = () -> fail(id, "NotAllowedError", "Bluetooth ist ausgeschaltet.");
      startActivityForResult(new Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE), 4);
      return;
    }
    go.run();
  }

  void js(String s) { h.post(() -> web.evaluateJavascript(s, null)); }
  void done(int id, String json) { js("__n(" + id + ",true," + json + ")"); }
  void fail(int id, String name, String msg) { js("__n(" + id + ",false,{n:" + JSONObject.quote(name) + ",m:" + JSONObject.quote(msg) + "})"); }

  class Bridge {
    @JavascriptInterface public void call(int id, String m, String args) {
      h.post(() -> {
        try {
          JSONArray a = new JSONArray(args);
          switch (m) {
            case "pick": { JSONArray p = a.getJSONArray(0); ready(id, () -> pick(id, p)); break; }
            case "find": { String x = a.getString(0); ready(id, () -> find(id, x)); break; }
            case "connect": { String x = a.getString(0); ready(id, () -> { Conn o = conns.remove(x); if (o != null) o.close(); Conn c = new Conn(x, id); conns.put(x, c); c.open(); }); break; }
            case "disconnect": { Conn c = conns.get(a.getString(0)); if (c != null) c.drop(); done(id, "null"); break; }
            case "notify": conn(a).add(new Op(id, a.getInt(1), null, false)); break;
            case "write": conn(a).add(new Op(id, a.getInt(1), bytes(a.getString(2)), a.getBoolean(3))); break;
            case "awake": if (a.getBoolean(0)) getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON); else getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON); done(id, "null"); break;
            case "copy": ((ClipboardManager) getSystemService(CLIPBOARD_SERVICE)).setPrimaryClip(ClipData.newPlainText("Protokoll", a.getString(0))); done(id, "null"); break;
            default: fail(id, "Error", "Unbekannter Aufruf");
          }
        } catch (Exception e) { fail(id, "Error", String.valueOf(e.getMessage())); }
      });
    }
  }

  Conn conn(JSONArray a) throws Exception { Conn c = conns.get(a.getString(0)); if (c == null || !c.up) throw new Exception("nicht verbunden"); return c; }
  static byte[] bytes(String s) { byte[] b = new byte[s.length() / 2]; for (int i = 0; i < b.length; i++) b[i] = (byte) Integer.parseInt(s.substring(i * 2, i * 2 + 2), 16); return b; }
  static String hex(byte[] b) { StringBuilder s = new StringBuilder(); if (b != null) for (byte x : b) s.append(String.format("%02x", x)); return s.toString(); }
  static String nameOf(ScanResult r) { String n = r.getScanRecord() == null ? null : r.getScanRecord().getDeviceName(); return n != null ? n : r.getDevice().getName(); }

  interface Seen { void on(ScanResult r); }

  /** Startet eine Suche und beendet eine laufende vorher. */
  boolean scan(Seen seen, Runnable stopped) {
    if (stopScan != null) stopScan.run();
    BluetoothLeScanner sc = adapter().getBluetoothLeScanner();
    if (sc == null) return false;
    ScanCallback cb = new ScanCallback() { @Override public void onScanResult(int t, ScanResult r) { h.post(() -> seen.on(r)); } };
    stopScan = () -> { stopScan = null; try { sc.stopScan(cb); } catch (Exception e) { } stopped.run(); };
    sc.startScan(null, new ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build(), cb);
    return true;
  }

  void pick(int id, JSONArray prefixes) {
    List<BluetoothDevice> found = new ArrayList<>();
    List<String> names = new ArrayList<>();
    ArrayAdapter<String> list = new ArrayAdapter<>(this, android.R.layout.simple_list_item_1, names);
    boolean[] over = {false};
    AlertDialog dlg = new AlertDialog.Builder(this).setTitle("Lampen werden gesucht …")
      .setAdapter(list, (d, i) -> { if (over[0]) return; over[0] = true; if (stopScan != null) stopScan.run(); try { done(id, new JSONObject().put("id", found.get(i).getAddress()).put("name", names.get(i)).toString()); } catch (JSONException e) { fail(id, "Error", "Auswahl fehlgeschlagen"); } })
      .setNegativeButton("Abbrechen", (d, i) -> d.cancel())
      .setOnCancelListener(d -> { if (over[0]) return; over[0] = true; if (stopScan != null) stopScan.run(); fail(id, "NotFoundError", "Keine Lampe ausgewählt"); }).create();
    boolean ok = scan(r -> {
      if (over[0] || found.contains(r.getDevice())) return;
      String n = nameOf(r);
      boolean fit = prefixes.length() == 0 && n != null;
      for (int i = 0; i < prefixes.length(); i++) fit |= n != null && n.startsWith(prefixes.optString(i));
      if (!fit) return;
      found.add(r.getDevice()); names.add(n); list.notifyDataSetChanged(); dlg.setTitle("Lampe auswählen");
    }, () -> { });
    if (!ok) { fail(id, "NotSupportedError", "Bluetooth-Suche nicht möglich"); return; }
    dlg.show();
    h.postDelayed(() -> { if (!over[0] && found.isEmpty()) dlg.setTitle("Nichts gefunden. Ist das Licht an und Lighting Driver geschlossen?"); }, 10000);
  }

  void find(int id, String addr) {
    boolean[] over = {false};
    boolean ok = scan(r -> { if (over[0] || !r.getDevice().getAddress().equals(addr)) return; over[0] = true; if (stopScan != null) stopScan.run(); done(id, "null"); },
      () -> { if (!over[0]) { over[0] = true; fail(id, "AbortError", "Suche beendet"); } });
    if (!ok) { fail(id, "NotSupportedError", "Bluetooth-Suche nicht möglich"); return; }
    h.postDelayed(() -> { if (over[0]) return; over[0] = true; if (stopScan != null) stopScan.run(); fail(id, "NotFoundError", "nicht in der Nähe"); }, 15000);
  }

  static class Op { final int id, ch; final byte[] v; final boolean resp; Op(int id, int ch, byte[] v, boolean resp) { this.id = id; this.ch = ch; this.v = v; this.resp = resp; } }

  /** Eine Verbindung. Android erlaubt immer nur einen Vorgang gleichzeitig, deshalb die Warteschlange. */
  class Conn extends BluetoothGattCallback {
    final String addr; int wait; boolean up, closed; BluetoothGatt gatt; Op cur;
    final List<BluetoothGattCharacteristic> chars = new ArrayList<>();
    final ArrayDeque<Op> q = new ArrayDeque<>();
    Conn(String addr, int id) { this.addr = addr; wait = id; }
    void open() {
      gatt = adapter().getRemoteDevice(addr).connectGatt(MainActivity.this, false, this, BluetoothDevice.TRANSPORT_LE);
      h.postDelayed(() -> { if (wait != 0) end("Zeitüberschreitung beim Verbinden"); }, 15000);
    }
    void add(Op o) { q.add(o); pump(); }
    void pump() {
      if (cur != null || q.isEmpty() || closed) return;
      Op o = cur = q.poll();
      boolean ok = false;
      try { ok = o.v == null ? notifyOn(chars.get(o.ch)) : write(chars.get(o.ch), o); } catch (Exception e) { }
      if (!ok) finish(o, "Bluetooth ist beschäftigt"); else h.postDelayed(() -> finish(o, "Zeitüberschreitung beim Senden"), 4000);
    }
    boolean write(BluetoothGattCharacteristic c, Op o) {
      int t = o.resp ? BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT : BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE;
      if (Build.VERSION.SDK_INT >= 33) return gatt.writeCharacteristic(c, o.v, t) == BluetoothStatusCodes.SUCCESS;
      c.setWriteType(t); c.setValue(o.v); return gatt.writeCharacteristic(c);
    }
    boolean notifyOn(BluetoothGattCharacteristic c) {
      BluetoothGattDescriptor d = c.getDescriptor(CCCD);
      if (!gatt.setCharacteristicNotification(c, true) || d == null) return false;
      if (Build.VERSION.SDK_INT >= 33) return gatt.writeDescriptor(d, BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE) == BluetoothStatusCodes.SUCCESS;
      d.setValue(BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE); return gatt.writeDescriptor(d);
    }
    void finish(Op o, String err) { if (cur != o) return; cur = null; if (err == null) done(o.id, "null"); else fail(o.id, "NetworkError", err); pump(); }
    void drop() { if (gatt != null && up) gatt.disconnect(); else end("getrennt"); h.postDelayed(() -> end("getrennt"), 1500); }
    void close() { closed = true; if (gatt != null) { try { gatt.disconnect(); gatt.close(); } catch (Exception e) { } gatt = null; } }
    void end(String why) {
      if (closed) return;
      boolean was = up; up = false; close();
      if (conns.get(addr) == this) conns.remove(addr);
      if (wait != 0) { fail(wait, "NetworkError", why); wait = 0; }
      Op o = cur; cur = null;
      if (o != null) fail(o.id, "NetworkError", why);
      for (Op x : q) fail(x.id, "NetworkError", why);
      q.clear();
      if (was) js("__ev(" + JSONObject.quote(addr) + ",'off')");
    }
    @Override public void onConnectionStateChange(BluetoothGatt g, int st, int now) {
      h.post(() -> {
        if (closed) return;
        if (now == BluetoothProfile.STATE_CONNECTED) h.postDelayed(() -> { if (!closed && gatt != null && !gatt.discoverServices()) end("Dienste nicht lesbar"); }, 300);
        else if (now == BluetoothProfile.STATE_DISCONNECTED) end("Verbindung getrennt (Code " + st + ")");
      });
    }
    @Override public void onServicesDiscovered(BluetoothGatt g, int st) {
      h.post(() -> {
        if (closed || wait == 0) return;
        try {
          JSONArray all = new JSONArray(); chars.clear();
          for (BluetoothGattService s : g.getServices()) {
            String su = s.getUuid().toString();
            if (su.startsWith("00001800") || su.startsWith("00001801")) continue;
            JSONArray cs = new JSONArray();
            for (BluetoothGattCharacteristic c : s.getCharacteristics()) {
              int p = c.getProperties();
              cs.put(new JSONObject().put("i", chars.size()).put("u", c.getUuid().toString()).put("p", new JSONObject()
                .put("read", (p & BluetoothGattCharacteristic.PROPERTY_READ) != 0).put("write", (p & BluetoothGattCharacteristic.PROPERTY_WRITE) != 0)
                .put("writeWithoutResponse", (p & BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE) != 0).put("notify", (p & BluetoothGattCharacteristic.PROPERTY_NOTIFY) != 0)));
              chars.add(c);
            }
            all.put(new JSONObject().put("u", su).put("c", cs));
          }
          up = true; int id = wait; wait = 0; done(id, all.toString());
        } catch (Exception e) { end("Dienste nicht lesbar"); }
      });
    }
    @Override public void onCharacteristicWrite(BluetoothGatt g, BluetoothGattCharacteristic c, int st) { h.post(() -> { if (cur != null && cur.v != null) finish(cur, st == 0 ? null : "Senden abgelehnt (Code " + st + ")"); }); }
    @Override public void onDescriptorWrite(BluetoothGatt g, BluetoothGattDescriptor d, int st) { h.post(() -> { if (cur != null && cur.v == null) finish(cur, st == 0 ? null : "Code " + st); }); }
    @Override public void onCharacteristicChanged(BluetoothGatt g, BluetoothGattCharacteristic c) { if (Build.VERSION.SDK_INT < 33) got(c, c.getValue()); }
    @Override public void onCharacteristicChanged(BluetoothGatt g, BluetoothGattCharacteristic c, byte[] v) { got(c, v); }
    void got(BluetoothGattCharacteristic c, byte[] v) { String x = hex(v); h.post(() -> { int i = chars.indexOf(c); if (!closed && i >= 0) js("__ev(" + JSONObject.quote(addr) + ",'val'," + i + ",'" + x + "')"); }); }
  }
}
