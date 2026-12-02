---
pid: "p007"
slug: "receiver_tls_accept"
status: "closed"
resolution: "transferred"
reason: "已由 t011 修复合入 main（task done），转办闭环"
fix_ref: "t011"
---
# p007 接收端在接入主循环等待 TLS 握手

- 来源：codex_review_fei_bot.txt（F009）
- 现象：新连接的 TLS 握手未结束前，接收端主循环无法接纳下一个连接。
- 影响：慢握手阻塞合法发帧与取帧。单次等待可接近帧缓存有效期，影响编排观察。
- 根因：Receiver.get_request 在 socketserver 分发请求线程前同步调用 TLS wrap_socket，沿用默认的立即握手行为和 5 秒超时。POST/GET 共用此入口，HTTP 层鉴权随后才发生。[Python socketserver 契约](https://docs.python.org/3.14/library/socketserver.html)
- 测试缺口：screen_receiver 单测只验证地址。补接入并发测试，用可控握手替身验证其它合法请求能继续分发，并验证握手失败释放连接。
- 线索：`.scratch/review_fei_bot/reproduce.py` 中 F009 探针核对本机 socketserver 调用顺序与仓库实现。
- 处理：t011；resolution=transferred；reason=已由 t011 修复合入 main（task done），转办闭环
