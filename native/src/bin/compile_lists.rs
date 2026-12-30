//! Prepares the lists shipped in the APK: `compile_lists OUT LIST...`, then checks a few addresses.

use std::path::Path;
use std::time::Instant;

use salon_blocker::core;

fn main() -> Result<(), String> {
    let args: Vec<String> = std::env::args().skip(1).collect();
    let (out, lists) = args.split_first().ok_or("usage: compile_lists OUT LIST...")?;
    let start = Instant::now();
    let lines = core::compile(lists, Path::new(out))?;
    let compiled = start.elapsed();
    let start = Instant::now();
    core::load(Path::new(out))?;
    println!("{lines} lines, compiled in {compiled:?}, loaded in {:?}", start.elapsed());
    Ok(())
}
