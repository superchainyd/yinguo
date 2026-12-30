//! 在电脑上单独跑抖音核心，方便不装车机就核对接口。
fn main() {
    let a: Vec<String> = std::env::args().collect();
    let hg_port = a.get(2).and_then(|p| p.parse().ok()).unwrap_or(0);
    let hg_token = a.get(3).cloned().unwrap_or_default();
    let (port, token, _) = mydouyin_rust::server::start(&a[1], "", hg_port, &hg_token).expect("start");
    println!("{port} {token}");
    loop { std::thread::park(); }
}
