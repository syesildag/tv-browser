//! JNI entry points for `fr.salon.tv.blocker.Engine`.
//!
//! No panic may cross into Java, so every call goes through `guard`.

pub mod core;

use std::panic::{AssertUnwindSafe, catch_unwind};
use std::path::Path;

use jni::JNIEnv;
use jni::objects::{JClass, JObjectArray, JString};
use jni::sys::{jboolean, jint, jstring};

fn guard<T>(fallback: T, work: impl FnOnce() -> Option<T>) -> T {
    catch_unwind(AssertUnwindSafe(work)).ok().flatten().unwrap_or(fallback)
}

fn text(env: &mut JNIEnv, value: &JString) -> Option<String> {
    env.get_string(value).ok().map(Into::into)
}

fn reply(env: &mut JNIEnv, value: &str) -> jstring {
    env.new_string(value).map_or(std::ptr::null_mut(), |s| s.into_raw())
}

/// Returns the number of lines read, or -1.
#[unsafe(no_mangle)]
pub extern "system" fn Java_fr_salon_tv_blocker_Engine_compile<'a>(
    mut env: JNIEnv<'a>, _: JClass<'a>, lists: JObjectArray<'a>, out: JString<'a>,
) -> jint {
    guard(-1, || {
        let count = env.get_array_length(&lists).ok()?;
        let mut paths = Vec::new();
        for i in 0..count {
            let item: JString = env.get_object_array_element(&lists, i).ok()?.into();
            paths.push(text(&mut env, &item)?);
        }
        let out = text(&mut env, &out)?;
        core::compile(&paths, Path::new(&out)).ok().map(|n| n as jint)
    })
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_fr_salon_tv_blocker_Engine_load<'a>(
    mut env: JNIEnv<'a>, _: JClass<'a>, path: JString<'a>,
) -> jboolean {
    guard(0, || Some(core::load(Path::new(&text(&mut env, &path)?)).is_ok() as jboolean))
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_fr_salon_tv_blocker_Engine_check<'a>(
    mut env: JNIEnv<'a>, _: JClass<'a>, url: JString<'a>, source: JString<'a>, kind: JString<'a>,
) -> jboolean {
    guard(0, || {
        let (url, source) = (text(&mut env, &url)?, text(&mut env, &source)?);
        Some(core::check(&url, &source, &text(&mut env, &kind)?) as jboolean)
    })
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_fr_salon_tv_blocker_Engine_cosmetics<'a>(
    mut env: JNIEnv<'a>, _: JClass<'a>, url: JString<'a>,
) -> jstring {
    guard(std::ptr::null_mut(), || {
        let url = text(&mut env, &url)?;
        Some(reply(&mut env, &core::cosmetics(&url)))
    })
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_fr_salon_tv_blocker_Engine_generic<'a>(
    mut env: JNIEnv<'a>, _: JClass<'a>, classes: JString<'a>, ids: JString<'a>, exceptions: JString<'a>,
) -> jstring {
    guard(std::ptr::null_mut(), || {
        let (classes, ids) = (text(&mut env, &classes)?, text(&mut env, &ids)?);
        let exceptions = text(&mut env, &exceptions)?;
        Some(reply(&mut env, &core::generic(&classes, &ids, &exceptions)))
    })
}
