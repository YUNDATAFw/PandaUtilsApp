import requests
import hashlib

# 测试 1: 健康检查
print("=== 测试 1: 健康检查 ===")
r = requests.get('http://127.0.0.1:8080/health')
print(f"Status: {r.status_code}")
print(f"Response: {r.json()}")

# 测试 2: 下载小文件 (1MB)
print("\n=== 测试 2: 下载 small (1MB) ===")
r = requests.get('http://127.0.0.1:8080/download/small', stream=True)
print(f"Status: {r.status_code}")
print(f"Content-Length: {r.headers.get('Content-Length')}")
print(f"Content-Range: {r.headers.get('Content-Range')}")
print(f"Content-MD5: {r.headers.get('Content-MD5')}")
print(f"Content-Type: {r.headers.get('Content-Type')}")
data = r.content
print(f"Received: {len(data)} bytes")
print(f"MD5: {hashlib.md5(r.content).hexdigest()}")
print(f"Expected: 1048576 bytes (1MB)")

# 测试 3: Range 请求 (断点续传/多线程)
print("\n=== 测试 3: Range 请求 (前 100KB) ===")
headers = {'Range': 'bytes=0-102399'}
r = requests.get('http://127.0.0.1:8080/download/small', headers=headers, stream=True)
print(f"Status: {r.status_code}")
print(f"Content-Length: {r.headers.get('Content-Length')}")
print(f"Content-Range: {r.headers.get('Content-Range')}")
data = r.content
print(f"Received: {len(data)} bytes")

# 测试 4: Range 请求 (中间部分)
print("\n=== 测试 4: Range 请求 (中间 100KB) ===")
headers = {'Range': 'bytes=500000-600000'}
r = requests.get('http://127.0.0.1:8080/download/small', headers=headers, stream=True)
print(f"Status: {r.status_code}")
print(f"Content-Length: {r.headers.get('Content-Length')}")
print(f"Content-Range: {r.headers.get('Content-Range')}")

# 测试 5: 下载中等文件 (10MB)
print("\n=== 测试 5: 下载 medium (10MB) ===")
r = requests.get('http://127.0.0.1:8080/download/medium', stream=True)
print(f"Status: {r.status_code}")
print(f"Content-Length: {r.headers.get('Content-Length')}")
data = r.content
print(f"Received: {len(data)} bytes")
print(f"Expected: 10485760 bytes (10MB)")

print("\n=== 测试完成 ===")