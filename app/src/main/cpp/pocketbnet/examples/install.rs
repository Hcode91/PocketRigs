//! Describes or installs a product from a computer: `cargo run --release --example install -- s1 [folder]`.
use pocketbnet::battlenet::install;
use pocketbnet::support::Events;
use std::sync::atomic::{AtomicBool, AtomicU64, Ordering};

struct Print(AtomicU64);
impl Events for Print {
    fn log(&self, line: &str) { println!("log: {line}") }
    fn status(&self, text: &str) { println!("status: {text}") }
    fn checking(&self, _: u64, _: u64, _: u32, _: u32) {}
    fn sizes(&self, pending: u64, total: u64) { println!("sizes: {pending} to fetch, {total} in all") }
    fn progress(&self, done: u64, total: u64, files: u32, of: u32) {
        let step = done * 10 / total.max(1);
        if self.0.swap(step, Ordering::Relaxed) != step { println!("{done}/{total} bytes, {files}/{of} files") }
    }
    fn before_replace(&self) -> bool { true }
}

fn main() {
    let args: Vec<String> = std::env::args().skip(1).collect();
    println!("{:#}", install::describe(&args[0], "eu").expect("describe"));
    let Some(dir) = args.get(1) else { return };
    let request = serde_json::json!({ "product": args[0], "region": "eu", "locale": "enGB", "gameDir": dir, "maxWorkers": 16, "processWorkers": 2 });
    let request = install::Request::from_json(&request).expect("request");
    match install::run(&request, &AtomicBool::new(false), &Print(AtomicU64::new(99))) {
        Ok(done) => println!("done: {:#}", done.to_json()),
        Err(e) => { eprintln!("failed: {e:?}"); std::process::exit(1) }
    }
}
