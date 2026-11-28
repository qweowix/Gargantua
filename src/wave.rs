//! «Моя волна»: бесконечный поток под твой вкус. Затравки — то, что ты реально слушаешь (время, повторы,
//! свежесть), любимые и то, что ты дослушал уже в самой волне; по ним радио YT Music. Из радио берём в основном
//! новое, иногда знакомое, не крутим заслушанное и то, что ты обычно пропускаешь. Волна учится на ходу:
//! дослушал — трек становится затравкой, пропустил дважды одного артиста — артист выпадает до конца волны.
//! Сеть здесь не трогаем: радио передаёт вызывающий (на ПК — в фоне, на телефоне — ядро).

use std::collections::{HashMap, HashSet};

use crate::model::{first_artist, Track};
use crate::stats::Stats;

/// Одна волна: что уже было в очереди, что дослушал, что пропустил
#[derive(Clone, Default)]
pub struct Session {
    pub liked: Vec<Track>,
    pub heard: Vec<Track>,
    pub skipped: Vec<Track>,
    pub seen: HashSet<String>,
    pub seeds: HashSet<String>,
}

/// Та же песня, откуда бы ни пришла (у радио свои id)
pub fn song(t: &Track) -> String {
    let n = |s: &str| s.chars().filter(|c| c.is_alphanumeric()).flat_map(char::to_lowercase).collect::<String>();
    format!("{}|{}", n(&t.title), n(first_artist(&t.artist)))
}

fn artist(t: &Track) -> String {
    first_artist(&t.artist).to_lowercase()
}

struct Rng(u64);

impl Rng {
    fn f(&mut self) -> f32 {
        self.0 ^= self.0 << 13;
        self.0 ^= self.0 >> 7;
        self.0 ^= self.0 << 17;
        (self.0 >> 40) as f32 / (1u64 << 24) as f32
    }
}

const DAY_MS: i64 = 86_400_000;

impl Session {
    pub fn new(liked: Vec<Track>) -> Self {
        Session { liked, ..Default::default() }
    }

    /// Трек волны сменился: skipped — ушли с него почти сразу
    pub fn feedback(&mut self, t: &Track, skipped: bool) {
        let l = if skipped { &mut self.skipped } else { &mut self.heard };
        if !l.iter().any(|x| song(x) == song(t)) {
            l.push(t.clone());
        }
    }

    /// Артисты, которых в этой волне пропустили дважды
    fn banned(&self) -> HashSet<String> {
        let mut n: HashMap<String, u32> = HashMap::new();
        for t in &self.skipped {
            *n.entry(artist(t)).or_default() += 1;
        }
        n.into_iter().filter(|(_, c)| *c >= 2).map(|(a, _)| a).collect()
    }

    /// По чему искать дальше: 3 затравки, по возможности разных артистов. skips — ключи треков,
    /// которые ты обычно пропускаешь; now_ms — сейчас, seed — для случайности
    pub fn seeds(&self, st: &Stats, skips: &HashSet<String>, now_ms: i64, seed: u64) -> Vec<Track> {
        let mut rng = Rng(seed | 1);
        let banned = self.banned();
        let skipped: HashSet<String> = self.skipped.iter().map(song).collect();
        let mut pool: Vec<(Track, f32)> = vec![];
        // дослушанное в волне — сильнее всего, свежее — сильнее
        for (i, t) in self.heard.iter().rev().take(10).enumerate() {
            pool.push((t.clone(), 6.0 / (1.0 + i as f32 * 0.5)));
        }
        // то, что слушаешь: повторы, время и как давно
        let mut top: Vec<(&Track, f32)> = st
            .tracks
            .values()
            .filter(|s| s.plays > 0)
            .map(|s| {
                let days = if s.last > 0 { ((now_ms - s.last).max(0) / DAY_MS) as f32 } else { 365.0 };
                let score = (s.plays as f32).sqrt() * (s.ms as f32 / 60_000.0).ln_1p() * (1.0 + 2.0 * (-days / 14.0).exp());
                (&s.track, score)
            })
            .collect();
        top.sort_by(|a, b| b.1.total_cmp(&a.1).then_with(|| a.0.title.cmp(&b.0.title)));
        let best = top.first().map_or(1.0, |t| t.1.max(0.01));
        for (t, s) in top.into_iter().take(40) {
            pool.push((t.clone(), 3.0 * s / best));
        }
        for t in self.liked.iter().take(60) {
            pool.push((t.clone(), 1.5));
        }
        let mut seen_songs = HashSet::new();
        pool.retain(|(t, _)| {
            let k = song(t);
            !skipped.contains(&k) && !skips.contains(&t.key()) && !banned.contains(&artist(t)) && seen_songs.insert(k)
        });
        // по чему уже искали — почти не берём, но и не выкидываем: в долгой волне затравки иначе кончились бы
        for (t, w) in &mut pool {
            if self.seeds.contains(&song(t)) {
                *w *= 0.05;
            }
        }
        let mut out: Vec<Track> = vec![];
        while out.len() < 3 && !pool.is_empty() {
            // уже взятого артиста — с меньшим весом, чтобы волна не была радио одного исполнителя
            let w: Vec<f32> = pool.iter().map(|(t, w)| if out.iter().any(|o| artist(o) == artist(t)) { w * 0.15 } else { *w }).collect();
            let total: f32 = w.iter().sum();
            let mut r = rng.f() * total;
            let mut i = 0;
            while i + 1 < w.len() && r >= w[i] {
                r -= w[i];
                i += 1;
            }
            out.push(pool.swap_remove(i).0);
        }
        out
    }

    /// Из радио по затравкам — следующая порция (n треков), и запоминаем её как уже бывшую
    pub fn pick(&mut self, st: &Stats, skips: &HashSet<String>, seeds: &[Track], radios: Vec<Vec<Track>>, n: usize, now_ms: i64, seed: u64) -> Vec<Track> {
        let mut rng = Rng(seed | 1);
        self.seeds.extend(seeds.iter().map(song));
        let banned = self.banned();
        let by_song: HashMap<String, &crate::stats::TrackStat> = st.tracks.values().map(|s| (song(&s.track), s)).collect();
        let liked: HashSet<String> = self.liked.iter().map(song).collect();
        let mut seen = self.seen.clone();
        seen.extend(seeds.iter().map(song));
        let ok = |t: &Track, seen: &HashSet<String>| {
            let k = song(t);
            if seen.contains(&k) || skips.contains(&t.key()) || banned.contains(&artist(t)) || t.title.trim().is_empty() {
                return false;
            }
            // заслушанное прямо сейчас (часто и последние двое суток) волне не нужно
            !by_song.get(&k).is_some_and(|s| s.plays >= 3 && now_ms - s.last < 2 * DAY_MS)
        };
        let known = |t: &Track| liked.contains(&song(t)) || by_song.get(&song(t)).is_some_and(|s| s.plays > 0);
        // радио по очереди, по одному — чтобы порция не была одним радио подряд
        let mut fresh = vec![];
        let mut familiar = vec![];
        let longest = radios.iter().map(Vec::len).max().unwrap_or(0);
        for i in 0..longest {
            for r in &radios {
                let Some(t) = r.get(i) else { continue };
                if !ok(t, &seen) {
                    continue;
                }
                seen.insert(song(t));
                if known(t) { familiar.push(t.clone()) } else { fresh.push(t.clone()) }
            }
        }
        // и одна любимая, которую давно не слышал
        let comfort = by_song
            .values()
            .filter(|s| s.plays >= 3 && now_ms - s.last > 7 * DAY_MS && ok(&s.track, &seen))
            .max_by_key(|s| (s.plays, s.ms, s.track.key()))
            .map(|s| s.track.clone());
        // примерно каждый четвёртый — знакомый, остальное — новое
        let mut out: Vec<Track> = vec![];
        let (mut f, mut k) = (fresh.into_iter(), familiar.into_iter());
        let mut per: HashMap<String, u32> = HashMap::new();
        let mut later: Vec<Track> = vec![];
        while out.len() < n {
            let want_known = (out.len() + 1) % 4 == 0 || rng.f() < 0.08;
            let next = if want_known { k.next().or_else(|| f.next()) } else { f.next().or_else(|| k.next()) };
            let deferred = next.is_none();
            let Some(t) = next.or_else(|| later.pop()) else { break };
            let a = artist(&t);
            let c = per.entry(a.clone()).or_default();
            // не больше двух треков одного артиста за порцию и не подряд (отложенный — уже как получится)
            if *c >= 2 {
                continue;
            }
            if !deferred && out.last().is_some_and(|l| artist(l) == a) {
                later.insert(0, t);
                continue;
            }
            *c += 1;
            out.push(t);
        }
        if let Some(c) = comfort {
            seen.insert(song(&c));
            out.insert((out.len() / 2).min(out.len()), c);
        }
        self.seen.extend(out.iter().map(song));
        self.seen.extend(seeds.iter().map(song));
        out
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn t(id: &str, a: &str) -> Track {
        Track { id: id.into(), title: format!("song {id}"), artist: a.into(), ..Default::default() }
    }

    #[test]
    fn wave_mixes_new_and_learns() {
        let day = DAY_MS;
        let now = 1000 * day;
        let mut st = Stats::default();
        for (tr, plays, last) in [(t("1", "A"), 10, now - 10 * day), (t("2", "B"), 5, now - day / 2), (t("3", "C"), 4, now - 30 * day)] {
            let e = st.tracks.entry(tr.key()).or_default();
            e.track = tr;
            e.plays = plays;
            e.ms = plays as u64 * 180_000;
            e.last = last;
        }
        let mut s = Session::new(vec![t("9", "Z")]);
        let seeds = s.seeds(&st, &HashSet::new(), now, 42);
        assert_eq!(seeds.len(), 3);
        let artists: HashSet<String> = seeds.iter().map(artist).collect();
        assert_eq!(artists.len(), 3, "затравки — разные артисты");
        let radio = |p: &str| (0..12).map(|i| t(&format!("{p}{i}"), &format!("{p}art{}", i % 6))).chain([t("2", "B")]).collect::<Vec<_>>();
        let batch = s.pick(&st, &HashSet::new(), &seeds, vec![radio("x"), radio("y"), radio("z")], 20, now, 7);
        assert!(batch.len() >= 20, "20 из радио и, может, одна давняя любимая");
        // заслушанное вчера («2») не повторяем
        assert!(!batch.iter().any(|x| x.id == "2"));
        let mut per: HashMap<String, u32> = HashMap::new();
        for x in &batch {
            *per.entry(artist(x)).or_default() += 1;
        }
        assert!(per.values().all(|&c| c <= 2), "не больше двух треков артиста");
        assert!(batch.windows(2).all(|w| artist(&w[0]) != artist(&w[1])), "один артист не подряд");
        // вторая порция не повторяет первую
        let seeds2 = s.seeds(&st, &HashSet::new(), now, 43);
        let again = s.pick(&st, &HashSet::new(), &seeds2, vec![radio("x"), radio("w")], 20, now, 8);
        let first: HashSet<String> = batch.iter().map(song).collect();
        assert!(again.iter().all(|x| !first.contains(&song(x))));
        // пропустил артиста дважды — пропадает из волны
        s.feedback(&t("v0", "vart0"), true);
        s.feedback(&t("v6", "vart0"), true);
        let third = s.pick(&st, &HashSet::new(), &[], vec![radio("v")], 20, now, 9);
        assert!(!third.is_empty() && !third.iter().any(|x| artist(x) == "vart0"));
        // дослушанное становится главной затравкой
        s.feedback(&t("q", "Q"), false);
        let hits = (0..40).filter(|i| s.seeds(&st, &HashSet::new(), now, 100 + i).iter().any(|x| x.id == "q")).count();
        assert!(hits > 20, "дослушанное в волне — частая затравка ({hits}/40)");
    }
}
