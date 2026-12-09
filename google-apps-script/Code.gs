/**
 * Trip Tracker — Google Sheet backend
 *
 * Paste this whole file into Extensions > Apps Script of your Google Sheet,
 * then Deploy > New deployment > Web app (Execute as: Me, Who has access: Anyone).
 * See HOW-TO.md for the full steps.
 *
 * Sheets created automatically:
 *   Trips    – one row per trip (with the person's email)
 *   Stops    – one row per stop (where they stopped and for how long)
 *   Users    – registered emails (PIN is stored only as a salted hash)
 *   Sessions – logged-in phones. Delete a row to log that phone out.
 */

var OTP_MINUTES = 10;          // OTP is valid for 10 minutes
var OTP_RESEND_SECONDS = 60;   // wait before sending another OTP
var MAX_OTP_TRIES = 5;
var MAX_PIN_TRIES = 5;
var APP_NAME = 'Trip Tracker';

var HEADERS = {
  Trips: ['Trip ID', 'Email', 'Date', 'Start Time', 'End Time', 'Duration', 'Distance (km)',
          'Stops', 'Total Stopped', 'Ended', 'Start Location', 'End Location', 'Route Map',
          'Device', 'Uploaded At'],
  Stops: ['Trip ID', 'Email', 'Stop #', 'Arrived', 'Left', 'Duration', 'Minutes',
          'Place', 'Latitude', 'Longitude', 'Map'],
  Users: ['Email', 'PIN Hash', 'Salt', 'Registered At', 'Last Login', 'Device'],
  Sessions: ['Token Hash', 'Email', 'Device', 'Logged In At', 'Last Seen']
};

// ---------------------------------------------------------------- entry points

function doPost(e) {
  var out;
  try {
    var req = JSON.parse(e.postData.contents);
    switch (req.action) {
      case 'requestOtp': out = requestOtp(req); break;
      case 'verifyOtp':  out = verifyOtp(req); break;
      case 'pin':        out = pinLogin(req); break;
      case 'uploadTrip': out = uploadTrip(req); break;
      case 'me':         out = me(req); break;
      default:           out = err('Unknown action');
    }
  } catch (ex) {
    out = err('Server error: ' + ex.message);
  }
  return ContentService.createTextOutput(JSON.stringify(out))
    .setMimeType(ContentService.MimeType.JSON);
}

function doGet() {
  return ContentService.createTextOutput('Trip Tracker server is running.');
}

/** Run this once from the editor to create the sheets and grant permissions. */
function setup() {
  ensureSheets();
  MailApp.getRemainingDailyQuota();
  Logger.log('Setup done. Now Deploy > New deployment > Web app.');
}

// ---------------------------------------------------------------- login

function requestOtp(req) {
  var email = normEmail(req.email);
  if (!email) return err('Please enter a valid email address');
  var cache = CacheService.getScriptCache();
  if (cache.get('wait_' + email)) return err('Please wait a minute before requesting another OTP');

  var otp = String(Math.floor(100000 + Math.random() * 900000));
  cache.put('otp_' + email, JSON.stringify({ h: hash(otp, email), tries: 0 }), OTP_MINUTES * 60);
  cache.put('wait_' + email, '1', OTP_RESEND_SECONDS);

  MailApp.sendEmail({
    to: email,
    subject: APP_NAME + ' login code: ' + otp,
    htmlBody:
      '<div style="font-family:Arial,sans-serif;font-size:15px">' +
      '<p>Your ' + APP_NAME + ' login code is:</p>' +
      '<p style="font-size:30px;font-weight:bold;letter-spacing:6px">' + otp + '</p>' +
      '<p>It is valid for ' + OTP_MINUTES + ' minutes. If you did not request it, ignore this email.</p>' +
      '</div>'
  });
  return { ok: true };
}

function verifyOtp(req) {
  var email = normEmail(req.email);
  var cache = CacheService.getScriptCache();
  var raw = email && cache.get('otp_' + email);
  if (!raw) return err('OTP expired. Please request a new one');
  var st = JSON.parse(raw);
  if (st.tries >= MAX_OTP_TRIES) {
    cache.remove('otp_' + email);
    return err('Too many wrong attempts. Please request a new OTP');
  }
  if (hash(String(req.otp || '').trim(), email) !== st.h) {
    st.tries++;
    cache.put('otp_' + email, JSON.stringify(st), OTP_MINUTES * 60);
    return err('Wrong OTP (' + (MAX_OTP_TRIES - st.tries) + ' tries left)');
  }
  cache.remove('otp_' + email);
  var vt = Utilities.getUuid();
  cache.put('vt_' + vt, JSON.stringify({ email: email, tries: 0 }), 15 * 60);
  return { ok: true, verifyToken: vt, hasPin: !!findUser(email) };
}

/** After OTP: create PIN (new user / reset) or check PIN (existing user). Returns session token. */
function pinLogin(req) {
  var cache = CacheService.getScriptCache();
  var raw = cache.get('vt_' + req.verifyToken);
  if (!raw) return err('Session expired. Please start again');
  var vt = JSON.parse(raw);
  var email = vt.email;
  var pin = String(req.pin || '');
  if (!/^\d{4}$/.test(pin)) return err('PIN must be 4 digits');

  var lock = LockService.getScriptLock();
  lock.waitLock(20000);
  try {
    ensureSheets();
    var users = sheet('Users');
    var u = findUser(email);
    var now = new Date();
    if (!u || req.reset === true) {
      var salt = Utilities.getUuid();
      var row = [email, hash(pin, salt), salt, u ? u.values[3] : now, now, req.device || ''];
      if (u) users.getRange(u.row, 1, 1, row.length).setValues([row]);
      else users.appendRow(row);
    } else {
      if (hash(pin, u.values[2]) !== u.values[1]) {
        vt.tries++;
        if (vt.tries >= MAX_PIN_TRIES) {
          cache.remove('vt_' + req.verifyToken);
          return err('Too many wrong PINs. Please start again with a new OTP');
        }
        cache.put('vt_' + req.verifyToken, JSON.stringify(vt), 15 * 60);
        return err('Wrong PIN (' + (MAX_PIN_TRIES - vt.tries) + ' tries left)');
      }
      users.getRange(u.row, 5, 1, 2).setValues([[now, req.device || '']]);
    }
    cache.remove('vt_' + req.verifyToken);
    var token = Utilities.getUuid() + Utilities.getUuid();
    sheet('Sessions').appendRow([hash(token, 'session'), email, req.device || '', now, now]);
    return { ok: true, token: token, email: email };
  } finally {
    lock.releaseLock();
  }
}

function me(req) {
  var s = findSession(req.token);
  if (!s) return { ok: false, auth: false, error: 'Logged out. Please log in again' };
  return { ok: true, email: s.email };
}

// ---------------------------------------------------------------- trips

function uploadTrip(req) {
  var s = findSession(req.token);
  if (!s) return { ok: false, auth: false, error: 'Logged out. Please log in again' };
  var t = req.trip;
  if (!t || !t.start || !t.end) return err('Bad trip data');

  var lock = LockService.getScriptLock();
  lock.waitLock(20000);
  try {
    ensureSheets();
    var trips = sheet('Trips');
    var tripId = s.email + '-' + t.start;

    // Already uploaded? (e.g. phone retried) -> don't add twice
    var found = trips.getRange('A:A').createTextFinder(tripId).matchEntireCell(true).findNext();
    if (found) return { ok: true, duplicate: true };

    var stops = t.stops || [];
    var totalStopMs = 0;
    stops.forEach(function (st) { totalStopMs += (st[3] - st[2]); });
    var start = new Date(t.start), end = new Date(t.end);

    var waypoints = [];
    if (t.startLat != null) waypoints.push(t.startLat + ',' + t.startLng);
    stops.slice(0, 8).forEach(function (st) { waypoints.push(st[0] + ',' + st[1]); });
    if (t.endLat != null) waypoints.push(t.endLat + ',' + t.endLng);
    var route = waypoints.length >= 2 ? 'https://www.google.com/maps/dir/' + waypoints.join('/') : '';

    trips.appendRow([
      tripId, s.email, start, start, end, fmtDur(t.end - t.start),
      Math.round((t.km || 0) * 100) / 100, stops.length, fmtDur(totalStopMs),
      t.auto ? 'Auto (back at start)' : 'Manual',
      t.startLat != null ? place(t.startLat, t.startLng) : '',
      t.endLat != null ? place(t.endLat, t.endLng) : '',
      route, req.device || s.device || '', new Date()
    ]);
    var r = trips.getLastRow();
    trips.getRange(r, 3).setNumberFormat('dd MMM yyyy');
    trips.getRange(r, 4, 1, 2).setNumberFormat('hh:mm AM/PM');
    trips.getRange(r, 15).setNumberFormat('dd MMM yyyy hh:mm AM/PM');

    if (stops.length) {
      var rows = stops.map(function (st, i) {
        return [tripId, s.email, i + 1, new Date(st[2]), new Date(st[3]), fmtDur(st[3] - st[2]),
                Math.round((st[3] - st[2]) / 60000), place(st[0], st[1]), st[0], st[1],
                'https://www.google.com/maps?q=' + st[0] + ',' + st[1]];
      });
      var stopSheet = sheet('Stops');
      var first = stopSheet.getLastRow() + 1;
      stopSheet.getRange(first, 1, rows.length, rows[0].length).setValues(rows);
      stopSheet.getRange(first, 4, rows.length, 2).setNumberFormat('dd MMM yyyy hh:mm AM/PM');
    }
    touchSession(s);
    return { ok: true };
  } finally {
    lock.releaseLock();
  }
}

// ---------------------------------------------------------------- helpers

function ensureSheets() {
  var ss = SpreadsheetApp.getActiveSpreadsheet();
  Object.keys(HEADERS).forEach(function (name) {
    var sh = ss.getSheetByName(name);
    if (!sh) {
      sh = ss.insertSheet(name);
      sh.appendRow(HEADERS[name]);
      sh.getRange(1, 1, 1, HEADERS[name].length).setFontWeight('bold').setBackground('#DBEAFE');
      sh.setFrozenRows(1);
      if (name === 'Users' || name === 'Sessions') sh.hideSheet();
    }
  });
  var def = ss.getSheetByName('Sheet1');
  if (def && def.getLastRow() === 0 && ss.getSheets().length > 1) ss.deleteSheet(def);
}

function sheet(name) { return SpreadsheetApp.getActiveSpreadsheet().getSheetByName(name); }

function findUser(email) {
  var sh = sheet('Users');
  if (!sh || sh.getLastRow() < 2) return null;
  var cell = sh.getRange('A:A').createTextFinder(email).matchEntireCell(true).findNext();
  if (!cell) return null;
  return { row: cell.getRow(), values: sh.getRange(cell.getRow(), 1, 1, 6).getValues()[0] };
}

function findSession(token) {
  if (!token) return null;
  var sh = sheet('Sessions');
  if (!sh || sh.getLastRow() < 2) return null;
  var cell = sh.getRange('A:A').createTextFinder(hash(token, 'session')).matchEntireCell(true).findNext();
  if (!cell) return null;
  var v = sh.getRange(cell.getRow(), 1, 1, 5).getValues()[0];
  return { row: cell.getRow(), email: v[1], device: v[2] };
}

function touchSession(s) { sheet('Sessions').getRange(s.row, 5).setValue(new Date()); }

function normEmail(e) {
  e = String(e || '').trim().toLowerCase();
  return /^[^\s@]+@[^\s@]+\.[^\s@]+$/.test(e) ? e : '';
}

function hash(value, salt) {
  var bytes = Utilities.computeDigest(Utilities.DigestAlgorithm.SHA_256, salt + ':' + value);
  return bytes.map(function (b) { return ('0' + (b & 0xff).toString(16)).slice(-2); }).join('');
}

function fmtDur(ms) {
  var m = Math.max(0, Math.round(ms / 60000));
  return m >= 60 ? Math.floor(m / 60) + ' h ' + (m % 60) + ' min' : m + ' min';
}

/** Place name from coordinates (Google Maps). Falls back to coordinates. */
function place(lat, lng) {
  try {
    var res = Maps.newGeocoder().reverseGeocode(lat, lng);
    if (res.status === 'OK' && res.results.length) return res.results[0].formatted_address;
  } catch (e) {}
  return lat.toFixed(5) + ', ' + lng.toFixed(5);
}

function err(msg) { return { ok: false, error: msg }; }
