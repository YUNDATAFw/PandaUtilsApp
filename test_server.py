#!/usr/bin/env python3
"""
HTTP Test Server for HttpUtils library testing.
Supports: file download (range/resume/multi-thread), upload, SSE, WebSocket.
Test files are generated on-the-fly filled with zeros.
"""

import asyncio
import hashlib
import os
import ssl
from pathlib import Path
from aiohttp import web, web_ws
from aiohttp_sse import sse_response
import argparse
import logging

logging.basicConfig(level=logging.INFO, format='%(asctime)s [%(levelname)s] %(message)s')
logger = logging.getLogger(__name__)

# ==================== 配置 ====================
HTTP_HOST = '0.0.0.0'
HTTP_PORT = 8080
WS_PORT = 8081
SSL_PORT = 8443

# 测试文件大小配置
TEST_FILES = {
    'small': 1024 * 1024,          # 1MB
    'medium': 10 * 1024 * 1024,    # 10MB
    'large': 100 * 1024 * 1024,    # 100MB
    'xlarge': 1024 * 1024 * 1024,  # 1GB
}

# 存储上传的文件
UPLOAD_DIR = Path('./uploads')
UPLOAD_DIR.mkdir(exist_ok=True)

# ==================== 工具函数 ====================

def generate_zero_bytes(size: int) -> bytes:
    """生成指定大小的全零字节"""
    return b'\x00' * size

async def generate_zero_stream(size: int, chunk_size: int = 64*1024):
    """流式生成零字节，避免内存占用"""
    sent = 0
    chunk = b'\x00' * min(chunk_size, size)
    while sent < size:
        to_send = min(chunk_size, size - sent)
        yield chunk[:to_send]
        sent += to_send

def compute_md5(data: bytes) -> str:
    return hashlib.md5(data).hexdigest()

# ==================== 路由处理 ====================

async def index(request):
    """首页 - 显示可用测试端点"""
    html = """
    <html><body>
    <h1>HttpUtils Test Server</h1>
    <h2>下载测试</h2>
    <ul>
        <li><a href="/download/small">small (1MB)</a></li>
        <li><a href="/download/medium">medium (10MB)</a></li>
        <li><a href="/download/large">large (100MB)</a></li>
        <li><a href="/download/xlarge">xlarge (1GB)</a></li>
    </ul>
    <h2>其他测试</h2>
    <ul>
        <li><a href="/sse">SSE 测试</a></li>
        <li><a href="/ws">WebSocket 测试</a></li>
        <li>上传: POST /upload</li>
    </ul>
    </body></html>
    """
    return web.Response(text=html, content_type='text/html')

async def download_file(request):
    """文件下载 - 支持 Range 请求（断点续传/多线程）"""
    name = request.match_info['name']
    if name not in TEST_FILES:
        return web.Response(status=404, text=f'File {name} not found')

    total_size = TEST_FILES[name]
    range_header = request.headers.get('Range')
    
    # 计算范围
    start = 0
    end = total_size - 1
    
    if range_header:
        # Range: bytes=start-end
        try:
            range_str = range_header.replace('bytes=', '')
            parts = range_str.split('-')
            start = int(parts[0]) if parts[0] else 0
            end = int(parts[1]) if parts[1] else total_size - 1
        except:
            pass
    
    # 验证范围
    start = max(0, min(start, total_size - 1))
    end = min(end, total_size - 1)
    content_length = end - start + 1
    
    # 计算 MD5（用于校验）
    md5_hash = hashlib.md5()
    test_data = b'\x00' * content_length
    md5_hash.update(test_data)
    md5_value = md5_hash.hexdigest()
    
    headers = {
        'Content-Length': str(content_length),
        'Accept-Ranges': 'bytes',
        'Content-Type': 'application/octet-stream',
        'Content-MD5': md5_value,
        'ETag': f'W/"{md5_value}"',
    }
    
    if range_header:
        headers['Content-Range'] = f'bytes {start}-{end}/{total_size}'
        status = 206  # Partial Content
    else:
        status = 200
    
    # 流式响应
    async def stream_response(writer):
        sent = 0
        chunk_size = 64 * 1024
        while sent < content_length:
            chunk = b'\x00' * min(chunk_size, content_length - sent)
            await writer.write(chunk)
            sent += len(chunk)
    
    response = web.StreamResponse(status=status, headers=headers)
    await response.prepare(request)
    
    # 发送数据
    sent = 0
    chunk_size = 64 * 1024
    while sent < content_length:
        chunk = b'\x00' * min(chunk_size, content_length - sent)
        await response.write(chunk)
        sent += len(chunk)
    
    await response.write_eof()
    return response

async def upload_file(request):
    """文件上传 - 支持进度回调"""
    reader = await request.multipart()
    
    total_size = 0
    md5_hash = hashlib.md5()
    
    field = await reader.next()
    if field is None or field.name != 'file':
        return web.Response(status=400, text='No file field')
    
    filename = field.filename or 'unknown'
    filepath = UPLOAD_DIR / filename
    
    size = 0
    md5_hash = hashlib.md5()
    
    with open(filepath, 'wb') as f:
        while True:
            chunk = await field.read_chunk(64*1024)
            if not chunk:
                break
            f.write(chunk)
            size += len(chunk)
    
    # 计算 MD5
    with open(filepath, 'rb') as f:
        for chunk in iter(lambda: f.read(64*1024), b''):
            md5_hash.update(chunk)
    
    return web.json_response({
        'status': 'ok',
        'filename': filename,
        'size': size,
        'md5': md5_hash.hexdigest(),
        'path': str(filepath)
    })

async def sse_handler(request):
    """SSE 测试 - 每秒发送一个事件，直到客户端断开"""
    resp = web.StreamResponse(
        status=200,
        reason='OK',
        headers={
            'Content-Type': 'text/event-stream',
            'Cache-Control': 'no-cache',
            'Connection': 'keep-alive',
        }
    )
    await resp.prepare(request)
    
    i = 0
    try:
        while True:
            data = json.dumps({
                'id': i,
                'message': f'Event {i}',
                'timestamp': time.time()
            })
            # SSE 格式: data: <data>\n\n
            await resp.write(f"data: {json.dumps({'id': i, 'message': f'Event {i}', 'timestamp': time.time()})}\n\n".encode('utf-8'))
            await asyncio.sleep(1)
            i += 1
    except asyncio.CancelledError:
        pass
    except (ConnectionResetError, BrokenPipeError, asyncio.CancelledError, RuntimeError, OSError, Exception):
        pass
    finally:
        await resp.write_eof()
    return web.Response()

async def websocket_handler(request):
    """WebSocket 测试 - 回显服务"""
    ws = web.WebSocketResponse()
    await ws.prepare(request)
    
    async for msg in ws:
        if msg.type == web.WSMsgType.TEXT:
            # 回显消息
            await ws.send_str(f"Echo: {msg.data}")
        elif msg.type == web.WSMsgType.BINARY:
            await ws.send_bytes(msg.data)
        elif msg.type == web.WSMsgType.CLOSE:
            break
        elif msg.type == web.WSMsgType.ERROR:
            logger.error(f'WS error: {ws.exception()}')
    return ws

async def health_check(request):
    """健康检查"""
    return web.json_response({'status': 'ok', 'server': 'HttpUtils Test Server'})

# ==================== 启动入口 ====================

def create_app():
    app = web.Application()
    app.router.add_get('/', index)
    app.router.add_get('/health', health_check)
    app.router.add_get('/download/{name}', download_file)
    app.router.add_post('/upload', upload_file)
    app.router.add_get('/sse', sse_handler)
    app.router.add_get('/ws', websocket_handler)
    app.router.add_get('/ws/echo', websocket_handler)
    return app

async def start_servers(host, port, ws_port):
    app = create_app()
    
    # HTTP 服务器
    runner = web.AppRunner(app)
    await runner.setup()
    site = web.TCPSite(runner, host, port)
    await site.start()
    logger.info(f"HTTP server started on http://{host}:{port}")
    
    # WebSocket 服务器
    ws_app = web.Application()
    ws_app.router.add_get('/ws', websocket_handler)
    ws_app.router.add_get('/ws/echo', websocket_handler)
    ws_runner = web.AppRunner(ws_app)
    await ws_runner.setup()
    ws_site = web.TCPSite(ws_runner, host, ws_port)
    await ws_site.start()
    logger.info(f"WebSocket server started on ws://{host}:{ws_port}")
    
    # HTTPS (可选，需要证书)
    # ssl_context = ssl.create_default_context(ssl.Purpose.CLIENT_AUTH)
    # ssl_context.load_cert_chain('cert.pem', 'key.pem')
    # ssl_site = web.TCPSite(runner, host, SSL_PORT, ssl_context=ssl_context)
    # await ssl_site.start()
    
    return runner, ws_runner

async def main():
    parser = argparse.ArgumentParser(description='HttpUtils Test Server')
    parser.add_argument('--host', default=HTTP_HOST, help='Bind host')
    parser.add_argument('--port', type=int, default=HTTP_PORT, help='HTTP port')
    parser.add_argument('--ws-port', type=int, default=WS_PORT, help='WebSocket port')
    args = parser.parse_args()
    
    host = args.host
    port = args.port
    ws_port = args.ws_port
    
    logger.info("Starting HttpUtils Test Server...")
    logger.info(f"HTTP: http://{host}:{port}")
    logger.info(f"WebSocket: ws://{host}:{ws_port}")
    logger.info(f"Test files: {', '.join(f'{k} ({v/1024/1024:.0f}MB)' for k,v in TEST_FILES.items())}")
    
    runner, ws_runner = await start_servers(host, port, ws_port)
    
    try:
        await asyncio.Event().wait()  # 永久运行
    except KeyboardInterrupt:
        logger.info("Shutting down...")
    finally:
        await runner.cleanup()

if __name__ == '__main__':
    asyncio.run(main())