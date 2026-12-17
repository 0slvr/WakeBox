package com.wakebox.app;

import java.util.Locale;

/** Countries for the mobile number picker: ISO code followed by the dialing code. Iraq is first (the default). */
class CountryCodes {
    static final String[] ALL = ("IQ964 SA966 AE971 KW965 QA974 BH973 OM968 JO962 LB961 SY963 PS970 YE967 EG20 SD249 LY218 TN216 DZ213 MA212 MR222 SO252 DJ253 KM269 TR90 IR98 US1 CA1 GB44 DE49 FR33 IT39 ES34 PT351 NL31 BE32 LU352 CH41 AT43 SE46 NO47 DK45 FI358 IS354 IE353 PL48 CZ420 SK421 HU36 RO40 BG359 GR30 CY357 MT356 HR385 SI386 RS381 BA387 ME382 MK389 AL355 XK383 UA380 BY375 RU7 MD373 LT370 LV371 EE372 GE995 AM374 AZ994 KZ7 UZ998 TM993 KG996 TJ992 AF93 PK92 IN91 BD880 LK94 NP977 BT975 MV960 CN86 HK852 MO853 TW886 JP81 KR82 KP850 MN976 VN84 TH66 LA856 KH855 MM95 MY60 SG65 ID62 PH63 BN673 TL670 AU61 NZ64 PG675 FJ679 IL972 MX52 GT502 BZ501 SV503 HN504 NI505 CR506 PA507 CU53 HT509 DO1 JM1 TT1 BS1 BB1 CO57 VE58 EC593 PE51 BR55 BO591 PY595 CL56 AR54 UY598 GY592 SR597 NG234 GH233 CI225 SN221 ML223 NE227 TD235 BF226 GN224 SL232 LR231 TG228 BJ229 GM220 GW245 CV238 CM237 CF236 GA241 CG242 CD243 GQ240 AO244 ET251 ER291 KE254 UG256 TZ255 RW250 BI257 SS211 MZ258 MW265 ZM260 ZW263 BW267 NA264 ZA27 LS266 SZ268 MG261 MU230 SC248").split(" ");

    static String dial(int i) {
        return "+" + ALL[i].substring(2);
    }

    /** Flag emoji + country name in the app language + dialing code. */
    static String label(int i, String lang) {
        String iso = ALL[i].substring(0, 2);
        String flag = new String(Character.toChars(0x1F1E6 + iso.charAt(0) - 'A'))
                + new String(Character.toChars(0x1F1E6 + iso.charAt(1) - 'A'));
        String name = new Locale("", iso).getDisplayCountry(new Locale(lang));
        return flag + "  " + name + "  \u200E" + dial(i);
    }

    /** The country a saved number belongs to (longest dialing code wins, the first listed on a tie). -1 = none. */
    static int match(String number) {
        int best = -1;
        for (int i = 0; i < ALL.length; i++) {
            if (number.startsWith(dial(i)) && (best < 0 || dial(i).length() > dial(best).length())) best = i;
        }
        return best;
    }
}
