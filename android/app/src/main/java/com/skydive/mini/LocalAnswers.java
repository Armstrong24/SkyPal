package com.skydive.mini;

import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.BatteryManager;
import android.os.Build;
import android.os.Environment;
import android.os.StatFs;
import android.os.SystemClock;
import android.text.format.DateFormat;
import android.text.format.Formatter;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.FormatStyle;
import java.util.Date;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Free answers that run fully on the phone: unit changes, world clock and phone facts.
 * Written for SkyPal. Freedive showed which small tools help most; no freedive code is used.
 */
public final class LocalAnswers {

    private LocalAnswers() {
    }

    /** Returns a short reply, or null when the words are not a local question. */
    public static String answer(Context ctx, String raw) {
        if (raw == null) {
            return null;
        }
        String q = clean(raw);
        if (q.isEmpty()) {
            return null;
        }
        String r = phoneFact(ctx, q);
        if (r != null) {
            return r;
        }
        r = changeUnits(q);
        if (r != null) {
            return r;
        }
        return clockAnswer(q, Instant.now());
    }

    private static String clean(String raw) {
        String s = raw.trim().toLowerCase(Locale.ROOT).replace('\u2019', '\'')
                .replaceAll("\\s+", " ");
        while (s.length() > 0 && "?.!".indexOf(s.charAt(s.length() - 1)) >= 0) {
            s = s.substring(0, s.length() - 1).trim();
        }
        return s;
    }

    // ---------- Phone facts ----------

    private static String phoneFact(Context ctx, String q) {
        switch (q) {
            case "battery":
            case "battery level":
            case "battery percentage":
            case "what is my battery":
            case "what is my battery level":
            case "what is my battery percentage":
            case "how much battery is left":
            case "how much battery do i have":
            case "how much charge is left":
            case "how much battery is remaining":
                return batteryLevel(ctx);
            case "is it charging":
            case "is my phone charging":
            case "am i charging":
            case "charging status":
                return chargingState(ctx);
            case "free space":
            case "free storage":
            case "available storage":
            case "how much storage is free":
            case "how much storage is left":
            case "how much space is left":
            case "how much storage do i have left":
                try {
                    long bytes = new StatFs(Environment.getDataDirectory().getPath()).getAvailableBytes();
                    return bytes < 0 ? null : Formatter.formatFileSize(ctx, bytes) + " of storage is free.";
                } catch (Exception e) {
                    return null;
                }
            case "uptime":
            case "phone uptime":
            case "time since boot":
            case "how long has my phone been on":
            case "how long has my phone been running":
                return "Your phone has been on for " + formatUptime() + ".";
            case "android version":
            case "what is my android version":
            case "what android version do i have":
            case "what version of android am i running":
                return "This phone runs Android " + Build.VERSION.RELEASE + ".";
            case "what is the time":
            case "what time is it":
            case "current time":
                return DateFormat.getTimeFormat(ctx).format(new Date());
            case "what is the date":
            case "what is today's date":
            case "what day is it":
            case "date":
                return LocalDate.now().format(DateTimeFormatter.ofLocalizedDate(FormatStyle.FULL)
                        .withLocale(Locale.getDefault()));
            default:
                return null;
        }
    }

    private static String batteryLevel(Context ctx) {
        Intent i = ctx.registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
        if (i == null) {
            return null;
        }
        int level = i.getIntExtra(BatteryManager.EXTRA_LEVEL, -1);
        int full = i.getIntExtra(BatteryManager.EXTRA_SCALE, -1);
        if (level < 0 || full <= 0 || level > full) {
            return null;
        }
        int pct = Math.round(level * 100f / full);
        return "Battery is at " + pct + "%.";
    }

    private static String chargingState(Context ctx) {
        Intent i = ctx.registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
        if (i == null) {
            return null;
        }
        int st = i.getIntExtra(BatteryManager.EXTRA_STATUS, -1);
        if (st == BatteryManager.BATTERY_STATUS_CHARGING) {
            return "Yes, the phone is charging.";
        }
        if (st == BatteryManager.BATTERY_STATUS_FULL) {
            return "The battery is full.";
        }
        return "No, the phone is not charging.";
    }

    private static String formatUptime() {
        long secs = SystemClock.elapsedRealtime() / 1000L;
        long d = secs / 86400L;
        long h = (secs % 86400L) / 3600L;
        long m = (secs % 3600L) / 60L;
        StringBuilder out = new StringBuilder();
        if (d > 0) out.append(d).append(d == 1 ? " day" : " days");
        if (h > 0) out.append(out.length() > 0 ? ", " : "").append(h).append(h == 1 ? " hour" : " hours");
        if (m > 0) out.append(out.length() > 0 ? ", " : "").append(m).append(m == 1 ? " minute" : " minutes");
        if (out.length() == 0) out.append(secs).append(secs == 1 ? " second" : " seconds");
        return out.toString();
    }

    // ---------- Unit changes ----------

    private enum Kind { LENGTH, AREA, TIME, TEMP, VOLUME, WEIGHT, SPEED, DATA }

    private static final class Unit {
        final Kind kind;
        final String name;
        final BigDecimal factor;
        final BigDecimal shift;

        Unit(Kind kind, String name, String factor, String shift) {
            this.kind = kind;
            this.name = name;
            this.factor = new BigDecimal(factor);
            this.shift = new BigDecimal(shift);
        }
    }

    private static final Map<String, Unit> UNITS = new HashMap<>();

    private static void unit(Kind kind, String symbol, String factor, String shift, String names) {
        Unit u = new Unit(kind, symbol, factor, shift);
        UNITS.put(symbol, u);
        for (String n : names.split(",")) {
            UNITS.put(n.trim(), u);
        }
    }

    private static void registerUnits() {
        if (!UNITS.isEmpty()) {
            return;
        }
        // Length. Values in meters.
        unit(Kind.LENGTH, "mm", "0.001", "0", "millimeter,millimeters,millimetre,millimetres");
        unit(Kind.LENGTH, "cm", "0.01", "0", "centimeter,centimeters,centimetre,centimetres");
        unit(Kind.LENGTH, "m", "1", "0", "meter,meters,metre,metres");
        unit(Kind.LENGTH, "km", "1000", "0", "kilometer,kilometers,kilometre,kilometres");
        unit(Kind.LENGTH, "in", "0.0254", "0", "inch,inches");
        unit(Kind.LENGTH, "ft", "0.3048", "0", "foot,feet");
        unit(Kind.LENGTH, "yd", "0.9144", "0", "yard,yards");
        unit(Kind.LENGTH, "mi", "1609.344", "0", "mile,miles");
        // Area. Values in square meters.
        unit(Kind.AREA, "mm²", "0.000001", "0", "sq mm,square millimeter,square millimeters");
        unit(Kind.AREA, "cm²", "0.0001", "0", "sq cm,square centimeter,square centimeters");
        unit(Kind.AREA, "m²", "1", "0", "sq m,sqm,square meter,square meters,square metre,square metres");
        unit(Kind.AREA, "km²", "1000000", "0", "sq km,square kilometer,square kilometers");
        unit(Kind.AREA, "in²", "0.00064516", "0", "sq in,square inch,square inches");
        unit(Kind.AREA, "ft²", "0.09290304", "0", "sq ft,square foot,square feet");
        unit(Kind.AREA, "yd²", "0.83612736", "0", "sq yd,square yard,square yards");
        unit(Kind.AREA, "acre", "4046.8564224", "0", "ac,acres");
        unit(Kind.AREA, "ha", "10000", "0", "hectare,hectares");
        // Time. Values in seconds.
        unit(Kind.TIME, "ms", "0.001", "0", "millisecond,milliseconds");
        unit(Kind.TIME, "s", "1", "0", "second,seconds,sec,secs");
        unit(Kind.TIME, "min", "60", "0", "minute,minutes,mins");
        unit(Kind.TIME, "h", "3600", "0", "hour,hours,hr,hrs");
        unit(Kind.TIME, "day", "86400", "0", "day,days");
        unit(Kind.TIME, "week", "604800", "0", "week,weeks");
        // Temperature. Value = (x + shift) * factor, then divide by target factor and subtract target shift.
        unit(Kind.TEMP, "°C", "1", "0", "c,celsius,degrees celsius");
        unit(Kind.TEMP, "°F", "0.5555555555555556", "-32", "f,fahrenheit,degrees fahrenheit");
        unit(Kind.TEMP, "K", "1", "-273.15", "k,kelvin");
        // Volume. Values in liters.
        unit(Kind.VOLUME, "mL", "0.001", "0", "ml,milliliter,milliliters,millilitre,millilitres");
        unit(Kind.VOLUME, "L", "1", "0", "l,liter,liters,litre,litres");
        unit(Kind.VOLUME, "cubic cm", "0.001", "0", "cm3,cc,cubic centimeter,cubic centimeters");
        unit(Kind.VOLUME, "cubic m", "1000", "0", "m3,cubic meter,cubic meters,cubic metre,cubic metres");
        unit(Kind.VOLUME, "US gallon", "3.785411784", "0", "us gal,us gallon,us gallons");
        unit(Kind.VOLUME, "US quart", "0.946352946", "0", "us qt,us quart,us quarts");
        unit(Kind.VOLUME, "US pint", "0.473176473", "0", "us pt,us pint,us pints");
        unit(Kind.VOLUME, "US cup", "0.2365882365", "0", "us cup,us cups");
        unit(Kind.VOLUME, "US fl oz", "0.0295735295625", "0", "us fl oz,us fluid ounce,us fluid ounces");
        unit(Kind.VOLUME, "UK gallon", "4.54609", "0", "imperial gallon,imperial gallons,uk gallon,uk gallons");
        unit(Kind.VOLUME, "UK pint", "0.56826125", "0", "imperial pint,imperial pints,uk pint,uk pints");
        // Weight. Values in grams.
        unit(Kind.WEIGHT, "mg", "0.001", "0", "milligram,milligrams");
        unit(Kind.WEIGHT, "g", "1", "0", "gram,grams");
        unit(Kind.WEIGHT, "kg", "1000", "0", "kilogram,kilograms,kilo,kilos");
        unit(Kind.WEIGHT, "tonne", "1000000", "0", "tonne,tonnes,metric ton,metric tons");
        unit(Kind.WEIGHT, "stone", "6350.29318", "0", "stone,stones");
        unit(Kind.WEIGHT, "oz", "28.349523125", "0", "ounce,ounces");
        unit(Kind.WEIGHT, "lb", "453.59237", "0", "pound,pounds,lbs");
        // Speed. Values in km/h.
        unit(Kind.SPEED, "km/h", "1", "0", "kmh,kph,kilometers per hour,kilometres per hour");
        unit(Kind.SPEED, "m/s", "3.6", "0", "meters per second,metres per second");
        unit(Kind.SPEED, "mph", "1.609344", "0", "mi/h,miles per hour");
        // Data. Values in bytes.
        unit(Kind.DATA, "bit", "0.125", "0", "bits");
        unit(Kind.DATA, "B", "1", "0", "byte,bytes");
        unit(Kind.DATA, "kB", "1000", "0", "kb,kilobyte,kilobytes");
        unit(Kind.DATA, "MB", "1000000", "0", "megabyte,megabytes");
        unit(Kind.DATA, "GB", "1000000000", "0", "gigabyte,gigabytes");
        unit(Kind.DATA, "TB", "1000000000000", "0", "terabyte,terabytes");
        unit(Kind.DATA, "KiB", "1024", "0", "kibibyte,kibibytes");
        unit(Kind.DATA, "MiB", "1048576", "0", "mebibyte,mebibytes");
        unit(Kind.DATA, "GiB", "1073741824", "0", "gibibyte,gibibytes");
    }

    private static final Pattern SIMPLE_CHANGE = Pattern.compile(
            "^(?:convert\\s+|what\\s+is\\s+)?([+-]?\\d+(?:\\.\\d+)?)\\s*([a-z°²³/ ]+?)\\s+(?:to|in|into|as)\\s+([a-z°²³/ ]+?)$");
    private static final Pattern FEET_INCHES = Pattern.compile(
            "^(?:convert\\s+|what\\s+is\\s+)?(\\d+)\\s*(?:ft|feet|foot)\\s*(\\d+(?:\\.\\d+)?)\\s*(?:in|inch|inches)\\s+(?:to|in|into)\\s+([a-z°²³/ ]+)$");

    static String changeUnits(String q) {
        registerUnits();
        q = clean(q);
        Matcher fi = FEET_INCHES.matcher(q);
        if (fi.matches()) {
            Unit target = lookupUnit(fi.group(3));
            if (target == null || target.kind != Kind.LENGTH) {
                return null;
            }
            BigDecimal totalIn = new BigDecimal(fi.group(1)).multiply(new BigDecimal("12"))
                    .add(new BigDecimal(fi.group(2)));
            BigDecimal meters = totalIn.multiply(new BigDecimal("0.0254"));
            return fi.group(1) + " ft " + fi.group(2) + " in = " + number(meters.divide(target.factor, 10, RoundingMode.HALF_UP))
                    + " " + target.name;
        }
        Matcher m = SIMPLE_CHANGE.matcher(q);
        if (!m.matches()) {
            return null;
        }
        Unit from = lookupUnit(m.group(2));
        Unit to = lookupUnit(m.group(3));
        if (from == null || to == null || from.kind != to.kind) {
            return null;
        }
        BigDecimal x = new BigDecimal(m.group(1));
        BigDecimal value;
        if (from.kind == Kind.TEMP) {
            value = x.add(from.shift).multiply(from.factor);
            value = value.divide(to.factor, 10, RoundingMode.HALF_UP).subtract(to.shift);
        } else {
            value = x.multiply(from.factor).divide(to.factor, 10, RoundingMode.HALF_UP);
        }
        value = value.setScale(6, RoundingMode.HALF_UP).stripTrailingZeros();
        return number(x) + " " + from.name + " = " + number(value) + " " + to.name;
    }

    private static Unit lookupUnit(String raw) {
        String s = raw.trim().toLowerCase(Locale.ROOT)
                .replace("sq. ", "sq ").replace("square ", "square ");
        Unit u = UNITS.get(s);
        if (u != null) {
            return u;
        }
        if (s.equals("°c") || s.equals("℃")) return UNITS.get("°C");
        if (s.equals("°f") || s.equals("℉")) return UNITS.get("°F");
        if (s.equals("kb")) return UNITS.get("kB");
        if (s.equals("mb")) return UNITS.get("MB");
        if (s.equals("gb")) return UNITS.get("GB");
        if (s.equals("tb")) return UNITS.get("TB");
        if (s.equals("m2") || s.equals("m^2")) return UNITS.get("m²");
        if (s.equals("m3") || s.equals("m^3")) return UNITS.get("cubic m");
        if (s.equals("cm3") || s.equals("cm^3")) return UNITS.get("cubic cm");
        return null;
    }

    private static String number(BigDecimal v) {
        return v.stripTrailingZeros().toPlainString();
    }

    // ---------- World clock ----------

    private static final Map<String, String> ZONES = new HashMap<>();

    private static void zone(String id, String... names) {
        for (String n : names) {
            ZONES.put(n.toLowerCase(Locale.ROOT), id);
        }
    }

    private static void registerZones() {
        if (!ZONES.isEmpty()) {
            return;
        }
        zone("UTC", "utc", "gmt");
        zone("America/Vancouver", "vancouver");
        zone("America/Edmonton", "edmonton", "calgary");
        zone("America/Winnipeg", "winnipeg");
        zone("America/Toronto", "toronto", "montreal", "ottawa");
        zone("America/Los_Angeles", "los angeles", "san francisco", "seattle");
        zone("America/Denver", "denver");
        zone("America/Chicago", "chicago");
        zone("America/New_York", "new york", "new york city", "boston");
        zone("America/Mexico_City", "mexico city");
        zone("America/Sao_Paulo", "sao paulo", "são paulo");
        zone("Europe/London", "london");
        zone("Europe/Dublin", "dublin");
        zone("Europe/Paris", "paris");
        zone("Europe/Berlin", "berlin");
        zone("Europe/Madrid", "madrid");
        zone("Europe/Rome", "rome");
        zone("Europe/Moscow", "moscow");
        zone("Europe/Istanbul", "istanbul");
        zone("Africa/Cairo", "cairo");
        zone("Africa/Nairobi", "nairobi");
        zone("Africa/Lagos", "lagos");
        zone("Africa/Johannesburg", "johannesburg");
        zone("Asia/Dubai", "dubai");
        zone("Asia/Kolkata", "kolkata", "mumbai", "new delhi", "delhi", "bengaluru", "bangalore",
                "hyderabad", "chennai", "pune", "india");
        zone("Asia/Kathmandu", "kathmandu");
        zone("Asia/Bangkok", "bangkok");
        zone("Asia/Singapore", "singapore");
        zone("Asia/Manila", "manila");
        zone("Asia/Shanghai", "shanghai", "beijing", "guangzhou", "shenzhen");
        zone("Asia/Hong_Kong", "hong kong");
        zone("Asia/Taipei", "taipei");
        zone("Asia/Seoul", "seoul");
        zone("Asia/Tokyo", "tokyo", "japan");
        zone("Australia/Perth", "perth");
        zone("Australia/Adelaide", "adelaide");
        zone("Australia/Sydney", "sydney");
        zone("Australia/Melbourne", "melbourne");
        zone("Australia/Brisbane", "brisbane");
        zone("Pacific/Auckland", "auckland");
        zone("Pacific/Honolulu", "honolulu");
    }

    private static final Pattern[] CITY_QUESTIONS = {
            Pattern.compile("^what time is it(?: right)? now in (.+)$"),
            Pattern.compile("^what time is it in (.+)$"),
            Pattern.compile("^(?:what is the |current |local )?time in (.+)$"),
            Pattern.compile("^(.+?) (?:local )?time(?: now)?$")
    };
    private static final Pattern[] MEETING_QUESTIONS = {
            Pattern.compile("^(?:(\\d{4}-\\d{2}-\\d{2}) )?(\\d{1,2})(?::(\\d{2}))? ?(am|pm)? in (.+?) to (.+)$"),
            Pattern.compile("^(?:(\\d{4}-\\d{2}-\\d{2}) )?(\\d{1,2})(?::(\\d{2}))? ?(am|pm)? (.+?) to (.+)$")
    };
    private static final DateTimeFormatter CLOCK_FMT = DateTimeFormatter
            .ofPattern("HH:mm 'UTC'xxxxx, EEEE, MMMM d, uuuu", Locale.ENGLISH);

    private static String cityName(String raw) {
        String s = raw.trim();
        if (s.isEmpty()) return s;
        StringBuilder sb = new StringBuilder();
        for (String w : s.split(" ")) {
            if (sb.length() > 0) sb.append(' ');
            sb.append(Character.toUpperCase(w.charAt(0))).append(w.substring(1));
        }
        return sb.toString();
    }

    static String clockAnswer(String q, Instant now) {
        registerZones();
        q = clean(q);
        for (Pattern p : CITY_QUESTIONS) {
            Matcher m = p.matcher(q);
            if (m.matches()) {
                String asked = m.group(1).trim();
                String id = ZONES.get(asked);
                if (id != null) {
                    ZonedDateTime t = now.atZone(ZoneId.of(id));
                    return cityName(asked) + " · " + t.format(CLOCK_FMT);
                }
            }
        }
        for (Pattern p : MEETING_QUESTIONS) {
            Matcher m = p.matcher(q);
            if (!m.matches()) {
                continue;
            }
            String fromName = m.group(5).trim();
            String toName = m.group(6).trim();
            String fromId = ZONES.get(fromName);
            String toId = ZONES.get(toName);
            if (fromId == null || toId == null) {
                continue;
            }
            try {
                ZoneId fromZone = ZoneId.of(fromId);
                ZoneId toZone = ZoneId.of(toId);
                LocalDate day = m.group(1) != null ? LocalDate.parse(m.group(1))
                        : now.atZone(fromZone).toLocalDate();
                int hour = Integer.parseInt(m.group(2));
                int min = m.group(3) == null ? 0 : Integer.parseInt(m.group(3));
                String ap = m.group(4);
                if (ap != null) {
                    if (hour < 1 || hour > 12) {
                        return null;
                    }
                    hour = hour % 12 + (ap.equals("pm") ? 12 : 0);
                }
                if (hour > 23 || min > 59) {
                    return null;
                }
                LocalDateTime local = LocalDateTime.of(day, LocalTime.of(hour, min));
                ZonedDateTime from;
                try {
                    from = local.atZone(fromZone);
                } catch (Exception e) {
                    return null;
                }
                ZonedDateTime to = from.withZoneSameInstant(toZone);
                return cityName(fromName) + " · " + from.format(CLOCK_FMT) + "\n\u2192 "
                        + cityName(toName) + " · " + to.format(CLOCK_FMT);
            } catch (Exception e) {
                return null;
            }
        }
        return null;
    }
}
