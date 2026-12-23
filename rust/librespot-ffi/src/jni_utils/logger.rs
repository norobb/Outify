use jni::JavaVM;
use log::{Level, LevelFilter, Metadata, Record};
use std::ffi::CString;

const ANDROID_LOG_VERBOSE: i32 = 2;
const ANDROID_LOG_DEBUG: i32 = 3;
const ANDROID_LOG_INFO: i32 = 4;
const ANDROID_LOG_WARN: i32 = 5;
const ANDROID_LOG_ERROR: i32 = 6;

unsafe extern "C" {
    fn __android_log_write(prio: i32, tag: *const i8, text: *const i8) -> i32;
}

pub struct AndroidLogger {
    #[allow(dead_code)]
    jvm: JavaVM,
    verbose: bool,
}

/// What a debug build logs: everything of ours, and librespot only down to debug,
/// because its trace lines print access tokens.
fn verbose_level(target: &str) -> LevelFilter {
    if target.starts_with("librespot_ffi") {
        LevelFilter::Trace
    } else if target.starts_with("librespot") {
        LevelFilter::Debug
    } else {
        LevelFilter::Info
    }
}

impl AndroidLogger {
    /// Initialize the global logger.
    pub fn init(jvm: JavaVM, verbose: bool) -> Result<(), log::SetLoggerError> {
        let logger = AndroidLogger { jvm, verbose };
        log::set_boxed_logger(Box::new(logger))?;
        log::set_max_level(if verbose {
            LevelFilter::Trace
        } else {
            LevelFilter::Info
        });
        Ok(())
    }
}

fn log_to_ndk(level: Level, tag: &str, msg: &str) {
    let tag = if tag.is_empty() { "rust" } else { tag };
    let tag_c = CString::new(tag).unwrap_or_else(|_| CString::new("rust").unwrap());
    // if message contains NULs, fall back to a safe placeholder
    let msg_c = CString::new(msg).unwrap_or_else(|_| CString::new("invalid log message").unwrap());

    let prio = match level {
        Level::Error => ANDROID_LOG_ERROR,
        Level::Warn => ANDROID_LOG_WARN,
        Level::Info => ANDROID_LOG_INFO,
        Level::Debug => ANDROID_LOG_DEBUG,
        Level::Trace => ANDROID_LOG_VERBOSE,
    };

    unsafe {
        let _ = __android_log_write(
            prio,
            tag_c.as_ptr() as *const i8,
            msg_c.as_ptr() as *const i8,
        );
    }
}

impl log::Log for AndroidLogger {
    fn enabled(&self, metadata: &Metadata) -> bool {
        !self.verbose || metadata.level() <= verbose_level(metadata.target())
    }

    fn log(&self, record: &Record) {
        if !self.enabled(record.metadata()) {
            return;
        }

        let tag = record.target();
        let msg = format!("{}", record.args());
        log_to_ndk(record.level(), tag, &msg);
    }

    fn flush(&self) {}
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn librespot_trace_with_its_tokens_never_reaches_the_log() {
        assert!(Level::Trace <= verbose_level("librespot_ffi::spirc"));
        assert!(Level::Debug <= verbose_level("librespot_core::login5"));
        assert!(Level::Trace > verbose_level("librespot_core::login5"));
        assert!(Level::Trace > verbose_level("librespot_oauth"));
    }
}
