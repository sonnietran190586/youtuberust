//! Writes title, artist and album into audio files. The sound and every other tag stay as they are.

use lofty::config::WriteOptions;
use lofty::file::TaggedFileExt;
use lofty::probe::Probe;
use lofty::tag::{Accessor, Tag, TagExt};

/// An empty value removes that tag.
pub fn write(path: &str, title: &str, artist: &str, album: &str) -> Result<(), Box<dyn std::error::Error>> {
    let file = Probe::open(path)?.guess_file_type()?.read()?;
    let kind = file.primary_tag_type();
    let mut tag = match (file.tag(kind), file.first_tag()) {
        (Some(tag), _) => tag.clone(),
        (None, Some(other)) => {
            let mut tag = other.clone();
            tag.re_map(kind);
            tag
        }
        (None, None) => Tag::new(kind),
    };
    let value = |text: &str| Some(text.trim().to_owned()).filter(|text| !text.is_empty());
    match value(title) {
        Some(text) => tag.set_title(text),
        None => tag.remove_title(),
    }
    match value(artist) {
        Some(text) => tag.set_artist(text),
        None => tag.remove_artist(),
    }
    match value(album) {
        Some(text) => tag.set_album(text),
        None => tag.remove_album(),
    }
    tag.save_to_path(path, WriteOptions::default())?;
    Ok(())
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::player::RustAudioPlayer;
    use lofty::file::AudioFile;
    use std::path::{Path, PathBuf};

    fn copy_of(name: &str) -> PathBuf {
        let source = Path::new(env!("CARGO_MANIFEST_DIR")).join("tests/tags").join(name);
        let copy = std::env::temp_dir().join(format!("ferrodl_tags_{}_{name}", std::process::id()));
        std::fs::copy(source, &copy).unwrap();
        copy
    }

    fn sound(path: &Path) -> Vec<u8> {
        let mut player = RustAudioPlayer::open(path.to_str().unwrap()).unwrap();
        let (mut all, mut part) = (Vec::new(), [0; 4096]);
        while let Ok(read @ 1..) = player.read_pcm_bytes(&mut part) {
            all.extend_from_slice(&part[..read]);
        }
        all
    }

    #[test]
    fn writes_tags_and_keeps_sound_and_pictures() {
        for name in ["a.mp3", "a.m4a", "a.flac", "a.opus", "a.ogg", "a.wav"] {
            let path = copy_of(name);
            let text = path.to_str().unwrap();
            let pictures = |path: &Path| {
                let file = lofty::read_from_path(path).unwrap();
                file.primary_tag().map_or(0, |tag| tag.pictures().len())
            };
            // The player has no Opus decoder; mpv plays those.
            let before = (name != "a.opus").then(|| sound(&path));
            let pictures_before = pictures(&path);
            let duration = lofty::read_from_path(&path).unwrap().properties().duration();

            write(text, "Tiêu đề mới 🎵", "Ca sĩ", "").unwrap();

            let file = lofty::read_from_path(&path).unwrap();
            let tag = file.primary_tag().unwrap();
            assert_eq!(tag.title().as_deref(), Some("Tiêu đề mới 🎵"), "{name}");
            assert_eq!(tag.artist().as_deref(), Some("Ca sĩ"), "{name}");
            assert_eq!(tag.album(), None, "{name}");
            assert_eq!(file.properties().duration(), duration, "{name}");
            assert_eq!(pictures(&path), pictures_before, "{name}");
            if let Some(before) = before {
                assert!(!before.is_empty() && sound(&path) == before, "{name} sounds different");
            }
            std::fs::remove_file(path).unwrap();
        }
        let mp3 = copy_of("a.mp3");
        write(mp3.to_str().unwrap(), "x", "y", "z").unwrap();
        let file = lofty::read_from_path(&mp3).unwrap();
        assert!(!file.primary_tag().unwrap().pictures().is_empty());
        assert!(file.primary_tag().unwrap().date().is_some(), "other tags stay");
        std::fs::remove_file(mp3).unwrap();
    }

    #[test]
    fn refuses_what_is_not_audio() {
        let path = std::env::temp_dir().join(format!("ferrodl_tags_{}.mp3", std::process::id()));
        std::fs::write(&path, b"this is not music at all").unwrap();
        assert!(write(path.to_str().unwrap(), "a", "b", "c").is_err());
        assert_eq!(std::fs::read(&path).unwrap(), b"this is not music at all");
        std::fs::remove_file(path).unwrap();
    }
}
