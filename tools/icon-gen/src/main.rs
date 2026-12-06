use std::{env, process::ExitCode};

fn main() -> ExitCode {
    let args: Vec<String> = env::args().skip(1).collect();
    match args.as_slice() {
        [flag] if flag == "--version" => {
            println!("icon-gen {}", env!("CARGO_PKG_VERSION"));
            ExitCode::SUCCESS
        }
        [] => {
            println!("Usage: icon-gen --version");
            ExitCode::SUCCESS
        }
        _ => {
            eprintln!("Unsupported arguments: {}", args.join(" "));
            ExitCode::from(2)
        }
    }
}
