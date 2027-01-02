package com.modern.overlayinfo.newui;

/** Word of the day: Bahasa Melayu for daily conversation and
 *  the workplace, with Burmese translation. Bundled list, no
 *  internet, no fetch -- ten words per local day, alternating
 *  daily / workplace so both kinds keep coming. Pure. */
final class MalayWord {
    // {Bahasa Melayu, Burmese}
    static final String[][] DAILY = {
        {"selamat pagi", "မင်္ဂလာနံနက်ခင်းပါ"},
        {"selamat tengah hari", "မင်္ဂလာနေ့လယ်ခင်းပါ"},
        {"selamat petang", "မင်္ဂလာညနေခင်းပါ"},
        {"selamat malam", "ကောင်းသောညပါ"},
        {"apa khabar", "နေကောင်းလား"},
        {"khabar baik", "နေကောင်းပါတယ်"},
        {"terima kasih", "ကျေးဇူးတင်ပါတယ်"},
        {"sama-sama", "ရပါတယ်"},
        {"tolong", "ကျေးဇူးပြုပြီး"},
        {"maaf", "ခွင့်လွှတ်ပါ"},
        {"ya", "ဟုတ်ကဲ့"},
        {"tidak", "မဟုတ်ဘူး"},
        {"boleh", "ရတယ်"},
        {"tidak boleh", "မရဘူး"},
        {"tunggu", "စောင့်ပါ"},
        {"sekejap", "ခဏလေး"},
        {"sekarang", "အခု"},
        {"nanti", "နောက်မှ"},
        {"hari ini", "ဒီနေ့"},
        {"esok", "မနက်ဖြန်"},
        {"semalam", "မနေ့က"},
        {"pagi", "မနက်"},
        {"malam", "ည"},
        {"makan", "စားတယ်"},
        {"minum", "သောက်တယ်"},
        {"air", "ရေ"},
        {"lapar", "ဗိုက်ဆာတယ်"},
        {"haus", "ရေငတ်တယ်"},
        {"penat", "ပင်ပန်းတယ်"},
        {"sakit", "နေမကောင်းဘူး"},
        {"tandas", "အိမ်သာ"},
        {"di mana", "ဘယ်မှာလဲ"},
        {"berapa", "ဘယ်လောက်လဲ"},
        {"mahal", "ဈေးကြီးတယ်"},
        {"murah", "ဈေးသက်သာတယ်"},
        {"dekat", "နီးတယ်"},
        {"jauh", "ဝေးတယ်"},
        {"kiri", "ဘယ်ဘက်"},
        {"kanan", "ညာဘက်"},
        {"lurus", "တည့်တည့်"},
        {"berhenti", "ရပ်ပါ"},
        {"jalan", "လမ်း"},
        {"rumah", "အိမ်"},
        {"kedai", "ဆိုင်"},
        {"wang", "ပိုက်ဆံ"},
        {"telefon", "ဖုန်း"},
        {"kawan", "သူငယ်ချင်း"},
        {"keluarga", "မိသားစု"},
        {"faham", "နားလည်တယ်"},
        {"tidak faham", "နားမလည်ဘူး"},
        {"perlahan-lahan", "ဖြည်းဖြည်းချင်း"},
        {"lagi sekali", "နောက်တစ်ခါ"},
        {"betul", "မှန်တယ်"},
        {"salah", "မှားတယ်"},
        {"baik", "ကောင်းတယ်"},
        {"cepat", "မြန်မြန်"},
        {"lambat", "နှေးတယ်"},
        {"panas", "ပူတယ်"},
        {"sejuk", "အေးတယ်"},
        {"hujan", "မိုးရွာတယ်"},
        {"tolong saya", "ကျွန်တော့်ကို ကူညီပါ"},
        {"jumpa lagi", "နောက်မှတွေ့မယ်"},
        {"hati-hati", "သတိထားပါ"},
        {"selamat jalan", "သွားလမ်းသာပါစေ"},
        {"selamat datang", "ကြိုဆိုပါတယ်"},
        {"selamat hari jadi", "မွေးနေ့မင်္ဂလာပါ"},
        {"tahniah", "ဂုဏ်ယူပါတယ်"},
        {"bagus", "တော်တယ်"},
        {"cantik", "လှတယ်"},
        {"sedap", "အရသာရှိတယ်"},
        {"kenyang", "ဗိုက်ဝပြီ"},
        {"tidur", "အိပ်တယ်"},
        {"bangun", "နိုးတယ်"},
        {"pergi", "သွားတယ်"},
        {"balik", "ပြန်တယ်"},
        {"datang", "လာတယ်"},
        {"duduk", "ထိုင်ပါ"},
        {"masuk", "ဝင်ပါ"},
        {"keluar", "ထွက်ပါ"},
        {"buka", "ဖွင့်ပါ"},
        {"tutup", "ပိတ်ပါ"},
        {"ambil", "ယူပါ"},
        {"beri", "ပေးပါ"},
        {"lihat", "ကြည့်ပါ"},
        {"dengar", "နားထောင်ပါ"},
        {"cakap", "ပြောတယ်"},
        {"tanya", "မေးတယ်"},
        {"jawab", "ဖြေတယ်"},
        {"tahu", "သိတယ်"},
        {"mahu", "လိုချင်တယ်"},
        {"perlu", "လိုအပ်တယ်"},
        {"suka", "ကြိုက်တယ်"},
        {"sayang", "ချစ်တယ်"},
        {"rindu", "လွမ်းတယ်"},
        {"gembira", "ပျော်တယ်"},
        {"sedih", "ဝမ်းနည်းတယ်"},
        {"marah", "စိတ်ဆိုးတယ်"},
        {"takut", "ကြောက်တယ်"},
        {"risau", "စိတ်ပူတယ်"},
    };
    static final String[][] WORK = {
        {"kerja", "အလုပ်"},
        {"pejabat", "ရုံး"},
        {"bos", "သူဌေး"},
        {"rakan sekerja", "လုပ်ဖော်ကိုင်ဖက်"},
        {"pelanggan", "ဖောက်သည်"},
        {"mesyuarat", "အစည်းအဝေး"},
        {"jadual", "အချိန်ဇယား"},
        {"masa", "အချိန်"},
        {"lewat", "နောက်ကျတယ်"},
        {"awal", "စောတယ်"},
        {"cuti", "ခွင့်"},
        {"gaji", "လစာ"},
        {"kerja lebih masa", "အချိန်ပိုအလုပ်"},
        {"syif", "အလှည့်အလုပ်"},
        {"rehat", "နားချိန်"},
        {"siap", "ပြီးပြီ"},
        {"belum siap", "မပြီးသေးဘူး"},
        {"dalam proses", "လုပ်ဆောင်နေဆဲ"},
        {"semak", "စစ်ဆေးပါ"},
        {"hantar", "ပို့ပါ"},
        {"terima", "လက်ခံတယ်"},
        {"tandatangan", "လက်မှတ်"},
        {"dokumen", "စာရွက်စာတမ်း"},
        {"laporan", "အစီရင်ခံစာ"},
        {"tugas", "တာဝန်"},
        {"arahan", "ညွှန်ကြားချက်"},
        {"peraturan", "စည်းမျဉ်း"},
        {"keselamatan", "လုံခြုံရေး"},
        {"bahaya", "အန္တရာယ်"},
        {"kecemasan", "အရေးပေါ်"},
        {"bantuan", "အကူအညီ"},
        {"masalah", "ပြဿနာ"},
        {"selesai", "ဖြေရှင်းပြီးပြီ"},
        {"rosak", "ပျက်တယ်"},
        {"baiki", "ပြင်ပါ"},
        {"alat", "ကိရိယာ"},
        {"mesin", "စက်"},
        {"stok", "ပစ္စည်းလက်ကျန်"},
        {"pesanan", "မှာယူမှု"},
        {"penghantaran", "ပို့ဆောင်မှု"},
        {"bayaran", "ငွေပေးချေမှု"},
        {"resit", "ပြေစာ"},
        {"harga", "ဈေးနှုန်း"},
        {"diskaun", "လျှော့ဈေး"},
        {"kontrak", "စာချုပ်"},
        {"jawatan", "ရာထူး"},
        {"temuduga", "အင်တာဗျူး"},
        {"pengalaman", "အတွေ့အကြုံ"},
        {"kemahiran", "ကျွမ်းကျင်မှု"},
        {"latihan", "သင်တန်း"},
        {"prestasi", "စွမ်းဆောင်ရည်"},
        {"sasaran", "ပစ်မှတ်"},
        {"tarikh akhir", "နောက်ဆုံးရက်"},
        {"keutamaan", "ဦးစားပေး"},
        {"sahkan", "အတည်ပြုပါ"},
        {"batalkan", "ပယ်ဖျက်ပါ"},
        {"tangguh", "ရွှေ့ဆိုင်းပါ"},
        {"sambung", "ဆက်လုပ်ပါ"},
        {"mulakan", "စတင်ပါ"},
        {"tamatkan", "အဆုံးသတ်ပါ"},
        {"kemas kini", "အပ်ဒိတ်လုပ်ပါ"},
        {"simpan", "သိမ်းပါ"},
        {"padam", "ဖျက်ပါ"},
        {"salin", "ကူးယူပါ"},
        {"cetak", "ပုံနှိပ်ပါ"},
        {"emel", "အီးမေးလ်"},
        {"kata laluan", "စကားဝှက်"},
        {"akaun", "အကောင့်"},
        {"log masuk", "လော့ဂ်အင်ဝင်ပါ"},
        {"log keluar", "လော့ဂ်အောက်ထွက်ပါ"},
        {"kongsi", "မျှဝေပါ"},
        {"fail", "ဖိုင်"},
        {"rangkaian", "ကွန်ရက်"},
        {"komputer", "ကွန်ပျူတာ"},
        {"pencetak", "ပရင်တာ"},
        {"skrin", "မျက်နှာပြင်"},
        {"papan kekunci", "ကီးဘုတ်"},
        {"pengecas", "အားသွင်းကြိုး"},
        {"bateri", "ဘက်ထရီ"},
        {"kualiti", "အရည်အသွေး"},
        {"kuantiti", "အရေအတွက်"},
        {"jumlah", "စုစုပေါင်း"},
        {"baki", "လက်ကျန်"},
        {"cukup", "လုံလောက်တယ်"},
        {"penuh", "ပြည့်တယ်"},
        {"kosong", "အလွတ်"},
        {"berat", "လေးတယ်"},
        {"ringan", "ပေါ့တယ်"},
        {"penting", "အရေးကြီးတယ်"},
        {"segera", "အရေးတကြီး"},
        {"percuma", "အခမဲ့"},
        {"wajib", "မဖြစ်မနေ"},
        {"dilarang", "တားမြစ်ထားသည်"},
        {"dibenarkan", "ခွင့်ပြုထားသည်"},
        {"masuk kerja", "အလုပ်ဝင်တယ်"},
        {"balik kerja", "အလုပ်ကပြန်တယ်"},
        {"ambil cuti", "ခွင့်ယူတယ်"},
        {"cuti sakit", "နေမကောင်းခွင့်"},
        {"cuti tahunan", "နှစ်စဉ်ခွင့်"},
        {"gaji pokok", "အခြေခံလစာ"},
        {"elaun", "ထောက်ပံ့ကြေး"},
        {"kenaikan gaji", "လစာတိုး"},
        {"berhenti kerja", "အလုပ်ထွက်တယ်"},
        {"mohon", "လျှောက်ထားတယ်"},
        {"lulus", "အောင်မြင်တယ်"},
        {"gagal", "ကျရှုံးတယ်"},
        {"usaha", "ကြိုးစားမှု"},
        {"kerjasama", "ပူးပေါင်းဆောင်ရွက်မှု"},
        {"pasukan", "အဖွဲ့"},
        {"ketua", "ခေါင်းဆောင်"},
        {"jabatan", "ဌာန"},
        {"cawangan", "ဌာနခွဲ"},
        {"kilang", "စက်ရုံ"},
        {"gudang", "ဂိုဒေါင်"},
        {"projek", "စီမံကိန်း"},
        {"bajet", "ဘတ်ဂျက်"},
        {"kos", "ကုန်ကျစရိတ်"},
        {"untung", "အမြတ်"},
        {"rugi", "အရှုံး"},
        {"jualan", "အရောင်း"},
        {"pasaran", "ဈေးကွက်"},
        {"perkhidmatan", "ဝန်ဆောင်မှု"},
        {"sokongan", "ထောက်ပံ့မှု"},
        {"maklum balas", "တုံ့ပြန်ချက်"},
        {"aduan", "တိုင်ကြားချက်"},
        {"cadangan", "အကြံပြုချက်"},
        {"keputusan", "ဆုံးဖြတ်ချက်"},
        {"persetujuan", "သဘောတူညီချက်"},
        {"syarat", "စည်းကမ်းချက်"},
        {"hari bekerja", "အလုပ်ရက်"},
        {"Isnin", "တနင်္လာနေ့"},
        {"Selasa", "အင်္ဂါနေ့"},
        {"Rabu", "ဗုဒ္ဓဟူးနေ့"},
        {"Khamis", "ကြာသပတေးနေ့"},
        {"Jumaat", "သောကြာနေ့"},
        {"Sabtu", "စနေနေ့"},
        {"Ahad", "တနင်္ဂနွေနေ့"},
    };

    static int count() { return DAILY.length + WORK.length; }

    /** Combined index: even = daily, odd = workplace,
     *  wrapping inside the shorter list first. Pure. */
    static String[] entryAt(int combinedIndex) {
        int n = count();
        int i = ((combinedIndex % n) + n) % n;
        // Interleave while both lists last, then the rest.
        int pairs = Math.min(DAILY.length, WORK.length);
        if (i < pairs * 2)
            return (i % 2 == 0) ? DAILY[i / 2] : WORK[i / 2];
        int rest = i - pairs * 2;
        return DAILY.length > WORK.length
                ? DAILY[pairs + rest] : WORK[pairs + rest];
    }

    /** Local epoch day for a timestamp + timezone offset. Pure. */
    static long localDay(long nowMs, long tzOffsetMs) {
        return Math.floorDiv(nowMs + tzOffsetMs, 86400000L);
    }

    static final int PER_DAY = 10;

    static String textOf(int index) {
        String[] e = entryAt(index);
        return e[0] + " \u2014 " + e[1];
    }

    /** Banner text for the local day containing nowMs. Pure. */
    static String textAt(long nowMs, long tzOffsetMs) {
        long day = localDay(nowMs, tzOffsetMs);
        return textOf((int) Math.floorMod(day, count()));
    }

    /** Pick n indices scanning forward from start, skipping
     *  known and excluded. If the list runs out (nearly all
     *  known), fills ignoring known so the banner never empties.
     *  Pure. */
    static java.util.List<Integer> pick(int start, int n,
            java.util.Set<Integer> known,
            java.util.Set<Integer> exclude) {
        java.util.List<Integer> out = new java.util.ArrayList<>();
        int total = count();
        for (int pass = 0; pass < 2 && out.size() < n; pass++) {
            for (int i = 0; i < total && out.size() < n; i++) {
                int idx = ((start + i) % total + total) % total;
                if (out.contains(idx)) continue;
                if (pass == 0 && (known.contains(idx)
                        || exclude.contains(idx))) continue;
                if (pass == 1 && exclude.contains(idx)
                        && total - exclude.size() >= n) continue;
                out.add(idx);
            }
        }
        return out;
    }

    static java.util.List<Integer> parseIndices(String csv) {
        java.util.List<Integer> out = new java.util.ArrayList<>();
        if (csv == null) return out;
        for (String part : csv.split(",")) {
            try {
                int v = Integer.parseInt(part.trim());
                if (v >= 0 && v < count() && !out.contains(v))
                    out.add(v);
            } catch (Exception ignored) {}
        }
        return out;
    }

    static String formatIndices(
            java.util.Collection<Integer> idx) {
        StringBuilder b = new StringBuilder();
        for (Integer i : idx) {
            if (b.length() > 0) b.append(',');
            b.append(i);
        }
        return b.toString();
    }

    private MalayWord() {}
}
