//! Shared blind tests. The host owns the clock, answers and score history.
//! Android omits default fields when serializing snapshots.
use crate::model::{Member, PlayAnchor, QueueItem, SessionSnapshot, Track};
use serde::{Deserialize, Serialize};
use unicode_normalization::UnicodeNormalization;

#[derive(Clone, Debug, Default, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "SCREAMING_SNAKE_CASE")]
pub enum Phase {
    #[default]
    Guess,
    Reveal,
    Done,
}

#[derive(Clone, Debug, PartialEq, Eq, Serialize, Deserialize)]
#[serde(default, rename_all = "camelCase")]
pub struct Config {
    pub rounds: usize,
    pub clip_seconds: i64,
    pub artist_only: bool,
    pub expert: bool,
    pub faster: bool,
    pub teams: bool,
    pub sudden_death: bool,
    pub impostor: bool,
    pub challenge: String,
}
impl Default for Config {
    fn default() -> Self {
        Self {
            rounds: 10,
            clip_seconds: 20,
            artist_only: false,
            expert: false,
            faster: false,
            teams: false,
            sudden_death: false,
            impostor: false,
            challenge: String::new(),
        }
    }
}

#[derive(Clone, Debug, Default, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct Round {
    pub track: Track,
    pub choices: Vec<String>,
    pub correct: i32,
    #[serde(default)]
    pub offset_ms: i64,
    #[serde(default, skip_serializing_if = "String::is_empty")]
    pub prompt: String,
}

#[derive(Clone, Debug, Default, PartialEq, Eq, Serialize, Deserialize)]
#[serde(default, rename_all = "camelCase")]
pub struct Guess {
    pub member_id: String,
    pub choice: i32,
    pub elapsed_ms: i64,
    pub points: i32,
}

#[derive(Clone, Debug, Default, PartialEq, Eq, Serialize, Deserialize)]
#[serde(default, rename_all = "camelCase")]
pub struct Score {
    pub member_id: String,
    pub name: String,
    pub color: i32,
    pub points: i32,
    pub correct: i32,
    pub correct_time_ms: i64,
    pub history: Vec<bool>,
}

#[derive(Clone, Debug, Default, PartialEq, Eq, Serialize, Deserialize)]
#[serde(default, rename_all = "camelCase")]
pub struct Game {
    pub config: Config,
    pub rounds: Vec<Round>,
    pub round: usize,
    pub phase: Phase,
    pub round_start_ms: i64,
    pub blitz_used_ms: i64,
    pub deadline_ms: i64,
    pub guesses: Vec<Guess>,
    pub scores: Vec<Score>,
    pub resume: Option<PlayAnchor>,
    #[serde(skip)]
    pub impostor_id: Option<String>,
}

/// Réponse écrite acceptée pour `title` : sans tenir compte de la casse, des accents, de la ponctuation ni des mentions
/// entre parenthèses ou crochets.
pub fn matches(input: &str, title: &str) -> bool {
    let normalize = |s: &str| {
        s.to_lowercase()
            .nfd()
            .filter(|c| c.is_alphanumeric())
            .collect::<String>()
    };
    let answer = normalize(input);
    let full = normalize(title);
    if full.is_empty() {
        return input.trim() == title.trim();
    }
    if answer.is_empty() {
        return false;
    }
    if answer == full {
        return true;
    }
    let brackets = regex::Regex::new(r"\[[^\]]*\]").unwrap();
    let bare = brackets.replace_all(title, " ");
    if answer == normalize(&bare) {
        return true;
    }
    let parentheses = regex::Regex::new(r"[(][^()]*[)]").unwrap();
    let mut with_brackets = title.to_owned();
    while parentheses.is_match(&with_brackets) {
        with_brackets = parentheses.replace_all(&with_brackets, " ").into_owned();
    }
    if answer == normalize(&with_brackets) { return true; }
    let mut bare = bare.into_owned();
    while parentheses.is_match(&bare) {
        bare = parentheses.replace_all(&bare, " ").into_owned();
    }
    answer == normalize(&bare)
}

impl Game {
    fn out(&self, id: &str) -> bool {
        self.config.challenge == "survival" && self.scores.iter().any(|s|
            s.member_id == id && s.history.iter().filter(|&&ok| !ok).count() >= 3)
    }

    fn duration(&self) -> i64 {
        if self.config.challenge == "blitz" {
            return (30_000 - self.blitz_used_ms).clamp(1, 5000);
        }
        let cut = if self.config.faster {
            self.round as i64 * 2000
        } else {
            0
        };
        (self.config.clip_seconds.clamp(10, 45) * 1000 - cut).max(3000)
    }
    fn sync_members(&mut self, members: &[Member]) {
        for m in members {
            if !self.scores.iter().any(|s| s.member_id == m.id) {
                self.scores.push(Score {
                    member_id: m.id.clone(),
                    name: m.name.clone(),
                    color: m.color,
                    ..Default::default()
                });
            }
        }
    }
    /// Only the host knows the assignment. Select the clip before redacting the game.
    pub fn track_for(&self, id: &str) -> &Track {
        if self.impostor_id.as_deref() == Some(id) {
            let main = &self.rounds[self.round].track;
            if let Some(other) = self.rounds.iter().cycle().skip(self.round + 1)
                .take(self.rounds.len()).find(|r| r.track.id != main.id) {
                return &other.track;
            }
        }
        &self.rounds[self.round].track
    }

    fn prepare(&mut self, start: i64, members: &[Member]) -> PlayAnchor {
        if self.config.impostor {
            let selected = rand::random_range(0..members.len());
            self.impostor_id = Some(members[selected].id.clone());
            let r = &mut self.rounds[self.round];
            r.choices = members.iter().enumerate().map(|(i, m)| format!("{} · {}", i+1, m.name)).collect();
            r.correct = selected as i32;
            r.offset_ms = 0;
            r.prompt = "Qui entend un autre morceau ? Discutez puis votez.".into();
        }
        let host = members.iter().find(|m| m.is_host).map_or("", |m| m.id.as_str());
        self.phase = Phase::Guess;
        self.round_start_ms = start;
        self.deadline_ms = start + self.duration();
        self.guesses.clear();
        let r = &self.rounds[self.round];
        PlayAnchor {
            item: Some(QueueItem {
                uid: format!("blind-{start}-{}", self.round),
                track: self.track_for(host).clone(),
                added_by: "blind".into(),
            }),
            position_ms: r.offset_ms,
            host_time_ms: start,
            playing: false,
        }
    }
    pub fn redact(&mut self, ui: bool) {
        self.resume = None;
        self.impostor_id = None;
        if self.phase == Phase::Done {
            return;
        }
        for (i, r) in self.rounds.iter_mut().enumerate() {
            if i > self.round {
                *r = Round {
                    correct: -1,
                    ..Default::default()
                }
            } else if i == self.round && self.phase == Phase::Guess {
                r.correct = -1;
                if ui {
                    let cover = if self.config.challenge == "pixel" {
                        std::mem::take(&mut r.track.cover)
                    } else { String::new() };
                    r.track = Track { cover, ..Default::default() };
                    if self.config.expert {
                        r.choices.clear();
                    }
                }
            }
        }
        if self.phase == Phase::Guess && (self.config.expert || self.config.impostor) {
            for g in &mut self.guesses {
                g.choice = -1;
            }
        }
    }
}

pub fn start(
    s: &mut SessionSnapshot,
    config: Config,
    rounds: Vec<Round>,
    now: i64,
) -> Result<(), String> {
    if s.blind.is_some()
        || (!s.shared() && config.challenge.is_empty())
        || s.members.is_empty()
        || rounds.is_empty()
        || rounds.len() > 50
        || (config.impostor && (s.members.len() < 3 || config.expert || config.artist_only
            || rounds.iter().all(|r| r.track.id == rounds[0].track.id)))
        || config.sudden_death
        || rounds.iter().any(|r| {
            r.choices.len() != 4
                || !(0..4).contains(&r.correct)
                || r.track.id.is_empty()
                || r.offset_ms < 0
        })
    {
        return Err("Partie indisponible. Vérifie la liste et les participants.".into());
    }
    let mut config = config;
    match config.challenge.as_str() {
        "survival" => config.faster = true,
        "pixel" | "blitz" | "" => {}
        _ => return Err("Mode inconnu".into()),
    }
    // Short playlists can cycle until the shared time budget runs out.
    let rounds = if config.challenge == "blitz" {
        config.rounds = 50;
        rounds.iter().cycle().take(config.rounds).cloned().collect()
    } else {
        rounds
    };
    let mut resume = s.anchor.clone();
    resume.position_ms = resume.position_at(now);
    resume.playing = false;
    resume.host_time_ms = now;
    let mut g = Game {
        config,
        rounds,
        resume: Some(resume),
        ..Default::default()
    };
    g.sync_members(&s.members);
    s.anchor = g.prepare(now + 4000, &s.members);
    s.blind = Some(g);
    s.version += 1;
    Ok(())
}

pub fn end(s: &mut SessionSnapshot) {
    if let Some(g) = s.blind.take() {
        s.anchor = g.resume.unwrap_or_default();
        s.version += 1;
    }
}

pub fn answer(
    s: &mut SessionSnapshot,
    by: &str,
    round: usize,
    choice: i32,
    text: Option<&str>,
    now: i64,
) {
    let Some(g) = s.blind.as_mut() else { return };
    if g.phase != Phase::Guess
        || g.out(by)
        || g.round != round
        || now < g.round_start_ms
        || now >= g.deadline_ms
        || !s.members.iter().any(|m| m.id == by)
        || g.guesses.iter().any(|v| v.member_id == by)
    {
        return;
    }
    let Some(r) = g.rounds.get(round) else { return };
    let choice = if g.config.expert {
        let Some(input) = text.filter(|t| !t.trim().is_empty() && t.encode_utf16().count() <= 256)
        else {
            return;
        };
        let expected = if r.prompt.is_empty() {
            &r.track.title
        } else {
            &r.choices[r.correct as usize]
        };
        if matches(input, expected) {
            r.correct
        } else {
            (r.correct + 1) % 4
        }
    } else {
        choice
    };
    if !(0..r.choices.len() as i32).contains(&choice) {
        return;
    }
    g.guesses.push(Guess {
        member_id: by.into(),
        choice,
        elapsed_ms: now - g.round_start_ms,
        points: 0,
    });
    s.version += 1;
    tick(s, now, false);
}

/// Called by the host timer. A failed clip skips scoring entirely.
pub fn tick(s: &mut SessionSnapshot, now: i64, failed: bool) {
    let Some(g) = s.blind.as_mut() else { return };
    match g.phase {
        Phase::Done => return,
        Phase::Guess if !failed => {
            if now < g.round_start_ms {
                return;
            }
            if now < g.deadline_ms
                && !s
                    .members
                    .iter()
                    .all(|m| g.out(&m.id) || g.guesses.iter().any(|v| v.member_id == m.id))
            {
                if s.anchor.playing {
                    return;
                }
                s.anchor.playing = true;
            } else {
                g.sync_members(&s.members);
                let correct = g.rounds[g.round].correct;
                let duration = g.duration();
                for score in &mut g.scores {
                    if g.config.challenge == "survival" && score.history.iter().filter(|&&ok| !ok).count() >= 3 {
                        continue;
                    }
                    let hit = g
                        .guesses
                        .iter_mut()
                        .find(|v| v.member_id == score.member_id && v.choice == correct);
                    score.history.push(hit.is_some());
                    if let Some(v) = hit {
                        v.points = 100
                            + (900.0 * (1.0 - v.elapsed_ms as f64 / duration as f64)).round()
                                as i32;
                        score.points += v.points;
                        score.correct += 1;
                        score.correct_time_ms += v.elapsed_ms;
                    }
                }
                g.phase = Phase::Reveal;
                if g.config.challenge == "blitz" {
                    g.blitz_used_ms += (now - g.round_start_ms).clamp(1, duration);
                    g.deadline_ms = now + 800;
                } else {
                    g.deadline_ms = now + 7000;
                }
                s.anchor.playing = true;
            }
        }
        Phase::Reveal if now < g.deadline_ms => return,
        _ => {
            if g.round + 1 >= g.rounds.len()
                || g.blitz_used_ms >= 30_000
                || s.members.iter().all(|m| g.out(&m.id))
                || (g.config.impostor && s.members.len() < 3) {
                g.phase = Phase::Done;
                g.deadline_ms = 0;
                s.anchor = PlayAnchor::default();
            } else {
                g.round += 1;
                s.anchor = g.prepare(now + if g.config.challenge == "blitz" { 1000 } else { 3000 }, &s.members);
            }
        }
    }
    s.version += 1;
}

#[cfg(test)]
mod tests {
    use super::matches;

    #[test]
    fn expert_titles_match_like_android_and_desktop() {
        let title = "State Of Grace (Acoustic Version) [Taylor’s Version]";
        assert!(matches(title, title));
        assert!(matches("State Of Grace (Acoustic Version)", title));
        assert!(matches("State Of Grace", title));
        assert!(matches("Song", "Song (Live (2026 Remaster))"));
        assert!(matches("Song", "Song [Live] [2026]"));
        assert!(!matches("State", title));
        assert!(!matches("", "[Intro]"));
        assert!(!matches("!!!", "(Intro)"));
    }
}
