mod asset_license;
mod catalog;
mod changes;
mod config;
mod generate;
mod gradient;
mod kotlin;
mod overrides;
mod reference;
mod registry;
mod svg;

use std::{path::PathBuf, process::ExitCode};

use clap::{Parser, Subcommand};

#[derive(Parser)]
#[command(version, about = "Generate static Compose icons from SVG assets")]
struct Cli {
    #[command(subcommand)]
    command: Option<Command>,
}

#[derive(Subcommand)]
enum Command {
    Catalog {
        #[arg(long, default_value = ".")]
        project_root: PathBuf,
        #[arg(long)]
        version: String,
        #[arg(long)]
        include_private: bool,
    },
    Registry {
        #[arg(long, default_value = ".")]
        project_root: PathBuf,
        #[arg(long)]
        include_private: bool,
        #[arg(long, value_delimiter = ',')]
        packs: Vec<String>,
    },
    Compare {
        before: PathBuf,
        after: PathBuf,
    },
    RenderRef {
        source: PathBuf,
        output: PathBuf,
        #[arg(long)]
        width: u32,
        #[arg(long)]
        height: u32,
    },
    Generate {
        #[arg(long, default_value = ".")]
        project_root: PathBuf,
        #[arg(long)]
        pack: Option<String>,
        #[arg(long)]
        include_private: bool,
    },
}

fn main() -> ExitCode {
    let result = match Cli::parse().command {
        Some(Command::Catalog {
            project_root,
            version,
            include_private,
        }) => catalog::export(&project_root, &version, include_private),
        Some(Command::Registry {
            project_root,
            include_private,
            packs,
        }) => registry::export(&project_root, include_private, &packs),
        Some(Command::Compare { before, after }) => changes::report(&before, &after),
        Some(Command::Generate {
            project_root,
            pack,
            include_private,
        }) => generate::run(&project_root, pack.as_deref(), include_private),
        Some(Command::RenderRef {
            source,
            output,
            width,
            height,
        }) => reference::render(&source, &output, width, height),
        None => {
            println!("Usage: icon-gen generate --help");
            Ok(())
        }
    };
    if let Err(error) = result {
        eprintln!("{error:#}");
        return ExitCode::from(1);
    }
    ExitCode::SUCCESS
}
