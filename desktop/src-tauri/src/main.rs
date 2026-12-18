// Jendela konsol Windows disembunyikan pada build rilis.
#![cfg_attr(not(debug_assertions), windows_subsystem = "windows")]

fn main() {
    wavelist_desktop_lib::run()
}
