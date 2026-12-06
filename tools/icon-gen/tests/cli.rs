use std::process::Command;

#[test]
fn reports_the_generator_version() {
    let output = Command::new(env!("CARGO_BIN_EXE_icon-gen"))
        .arg("--version")
        .output()
        .expect("start icon-gen");
    assert!(output.status.success());
    let expected = concat!("icon-gen ", env!("CARGO_PKG_VERSION"), "\n");
    assert_eq!(String::from_utf8(output.stdout).unwrap(), expected);
}

#[test]
fn unknown_options_fail_with_a_diagnostic() {
    let output = Command::new(env!("CARGO_BIN_EXE_icon-gen"))
        .arg("--invalid")
        .output()
        .expect("start icon-gen");
    assert_eq!(output.status.code(), Some(2));
    assert!(
        String::from_utf8(output.stderr)
            .unwrap()
            .contains("--invalid")
    );
}
