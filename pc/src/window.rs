//! The program's own window (Windows). It runs as a separate process, so closing it leaves the box running.
use tao::dpi::LogicalSize;
use tao::event::{Event, WindowEvent};
use tao::event_loop::{ControlFlow, EventLoop};
use tao::window::{Icon, WindowBuilder};
use wry::{WebContext, WebViewBuilder};

pub fn show(url: &str) -> Result<(), Box<dyn std::error::Error>> {
    let event_loop = EventLoop::new();
    let window = WindowBuilder::new()
        .with_title("WakeBox")
        .with_window_icon(Icon::from_rgba(include_bytes!("icon.rgba").to_vec(), 64, 64).ok())
        .with_inner_size(LogicalSize::new(960.0, 680.0))
        .build(&event_loop)?;
    let mut context = WebContext::new(Some(crate::config::path().with_file_name("window")));
    let webview = WebViewBuilder::with_web_context(&mut context).with_url(url).build(&window)?;
    std::thread::spawn(|| {
        let mut misses = 0;
        while misses < 3 {
            std::thread::sleep(std::time::Duration::from_secs(1));
            let up = std::net::TcpStream::connect("127.0.0.1:47615").is_ok();
            misses = if up { 0 } else { misses + 1 };
        }
        std::process::exit(0);
    });
    event_loop.run(move |event, _, flow| {
        let _keep = &webview;
        *flow = ControlFlow::Wait;
        if let Event::WindowEvent { event: WindowEvent::CloseRequested, .. } = event {
            *flow = ControlFlow::Exit;
        }
    });
}
