//! Ядро BlackHole для Android. Общие модули — те же файлы, что у плеера на ПК (../../src), здесь только
//! тонкий слой «метод + JSON → JSON» для Kotlin. Один вход через JNI: Core.call(method, args).
//! Ответ: {"ok": ...} или {"err": "код или текст"}. Всё блокирующее — Kotlin зовёт из фонового потока.

#![allow(dead_code)]

#[path = "../../../src/model.rs"]
pub mod model;
#[path = "../../../src/util.rs"]
pub mod util;
#[path = "../../../src/ytw.rs"]
pub mod ytw;
#[path = "../../../src/ytmusic.rs"]
pub mod ytmusic;
#[path = "../../../src/soundcloud.rs"]
pub mod soundcloud;
#[path = "../../../src/spotify.rs"]
pub mod spotify;
#[path = "../../../src/apple.rs"]
pub mod apple;
#[path = "../../../src/yandex.rs"]
pub mod yandex;
#[path = "../../../src/lyrics.rs"]
pub mod lyrics;
#[path = "../../../src/spicy.rs"]
pub mod spicy;
#[path = "../../../src/stats.rs"]
pub mod stats;
#[path = "../../../src/home.rs"]
pub mod home;
#[path = "../../../src/wave.rs"]
pub mod wave;
#[path = "../../../src/cloud.rs"]
pub mod cloud;
#[path = "../../../src/qr.rs"]
pub mod qr;
#[path = "../../../src/connect.rs"]
pub mod connect;
#[path = "../../../src/fx.rs"]
pub mod fx;
#[path = "../../../src/journal.rs"]
pub mod journal;

#[path = "../../../src/graph.rs"]
pub mod graph;
#[path = "../../../src/universe.rs"]
pub mod universe;
#[path = "../../../src/explore.rs"]
pub mod explore;
#[path = "../../../src/dna.rs"]
pub mod dna;
#[path = "../../../src/musicbrainz.rs"]
pub mod musicbrainz;
#[path = "../../../src/taste.rs"]
pub mod taste;
#[path = "../../../src/rooms.rs"]
pub mod rooms;
#[path = "../../../src/guess.rs"]
pub mod guess;
#[path = "../../../src/duel.rs"]
pub mod duel;
mod api;
mod eco;
#[cfg(target_os = "android")]
mod jni_entry;

pub use api::call;
