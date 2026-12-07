# PowerPost Backend

Backend khởi tạo bằng Java 21, Spring Boot 3.5, Maven và MySQL. Các dependency ban đầu gồm REST, Spring Data JPA, Spring Security/OAuth2 Resource Server, validation và WebSocket.

## Chạy local

1. Cài JDK 21 và chạy MySQL, tạo database `powerpost` (hoặc cấu hình `DB_URL`).
2. Đặt thông tin kết nối nếu khác mặc định:

```powershell
$env:DB_URL = "jdbc:mysql://localhost:3306/powerpost"
$env:DB_USERNAME = "root"
$env:DB_PASSWORD = "your-password"
```

3. Từ thư mục `powerpost/backend`, chạy:

```powershell
.\mvnw.cmd spring-boot:run
```

Backend mặc định chạy tại `http://localhost:8119`.

## Chạy test

Test dùng MySQL thật nhưng trên database riêng `powerpost_test` (tự tạo lần đầu, xem `src/test/resources/application-test.properties`), nên không đụng dữ liệu dev. Cần MySQL đang chạy và `.env` có `DB_USERNAME`, `DB_PASSWORD`, `JWT_SECRET_BASE64`.

```powershell
.\mvnw.cmd test
```

## API (DEV-1: auth, user, friend, presence · DEV-2: chat · DEV-3: call · thông báo)

| Method | Path | Ghi chú |
|---|---|---|
| POST | `/api/v1/auth/register`, `/login`, `/refresh`, `/logout` | public |
| GET, PATCH, PUT | `/api/v1/users/me` | |
| GET | `/api/v1/users/search?q=` | tối đa 20, kèm `relationship`: none, pending, incoming, friends |
| GET | `/api/v1/users/{id}` | hồ sơ công khai; presence chỉ hiện với bạn bè |
| GET | `/api/v1/friends` | danh sách bạn kèm `presence`, `lastSeen` |
| GET | `/api/v1/friends/requests` (`/incoming`, `/outgoing`) | |
| POST | `/api/v1/friends/requests` `{username}` hoặc `{targetUserId}` | 201 |
| POST | `/api/v1/friends/requests/{id}/accept`, `/reject` | chỉ người nhận |
| DELETE | `/api/v1/friends/{username}` | 204 |

WebSocket: `ws://localhost:8119/ws?token=<accessToken>`, frame JSON `{"type": "...", "data": {...}}`. Server gửi `presence`, `friend.request`, `friend.accepted`, `friend.removed`, `error`; client có thể gửi `ping`.

Cho module chat và call:
- Thêm lệnh WebSocket bằng một bean implements `realtime.RealtimeCommandHandler`, không cần sửa handler chung.
- Gửi sự kiện tới user bằng `RealtimeSessionRegistry.sendToUser(userId, type, data)`.
- Đánh dấu đang gọi bằng `PresenceService.setInCall(userId, true/false)`.
- Kiểm tra quan hệ bạn bè bằng `FriendService.areFriends(a, b)`.

### Chat, cuộc gọi, thông báo (REST)

| Method | Path | Ghi chú |
|---|---|---|
| GET | `/api/v1/conversations` | `[{peer, lastMessage, unread}]`, mới nhất trước |
| GET | `/api/v1/conversations/{username}/messages?before=&limit=` | tối đa 100, cũ → mới; tin của mình có `clientId`, `status` (sent/delivered/read) |
| GET | `/api/v1/calls` | lịch sử: `status` completed/missed/rejected/failed/cancelled, `duration` (giây) |
| GET | `/api/v1/notifications` | friend-request, request-accepted, missed-call |
| POST | `/api/v1/notifications/read-all`, `/{id}/read` | 204 |

### WebSocket cho chat và cuộc gọi

| Client → server | Server → client |
|---|---|
| `message.send {to, text, clientId}` | `message.status {clientId, id, peer, status}` cho người gửi (sent → delivered → read, hoặc failed), `message.new` cho người nhận |
| `message.read {peer}` | `message.status read` cho người gửi |
| `call.invite {to, media}` | `call.created`, `call.ringing`, `call.busy`, `call.missed`, `call.failed` cho người gọi; `call.incoming` cho người nhận |
| `call.accept / call.reject / call.end {callId}` | `call.accepted`, `call.rejected`, `call.ended`, `call.dismissed` (tab khác đã trả lời) |
| `call.connected {callId}` (trình duyệt báo media đã thông) | |
| `rtc.offer / rtc.answer / rtc.ice {callId, to, payload}` | chuyển nguyên `payload` sang tab đang gọi của bên kia, kèm `from` |

Quy tắc: chỉ bạn bè mới nhắn/gọi được (`NOT_FRIENDS`); `(sender_id, client_message_id)` UNIQUE nên gửi lại sau khi mất mạng không tạo tin trùng; mỗi người chỉ ở trong một cuộc gọi (`ActiveCallRegistry`, khóa theo userId nhỏ trước); đổ chuông quá 30 s → MISSED, chấp nhận mà 20 s chưa thông media → FAILED; đóng tab đang gọi thì cuộc gọi kết thúc. Thời gian chờ chỉnh bằng `app.call.ring-timeout-ms`, `app.call.connect-timeout-ms`.

Mã nguồn: `service/ChatService`, `realtime/ChatCommandHandler`, `call/*` (`CallService`, `ActiveCallRegistry`, `CallStore`, `CallCommandHandler`), `service/NotificationService`. Test: `ChatCallWebSocketTest`.

## Cấu trúc package

Luồng xử lý chính: `controller -> service -> repository -> entity/database`. Các package còn lại hỗ trợ trao đổi dữ liệu, cấu hình và bảo mật.

- `controller`: nhận và trả HTTP request/response.
- `service`: khai báo service; `service.impl` chứa lớp `@Service` triển khai nghiệp vụ.
- `repository`: các Spring Data repository thông thường.
- `repository.custom`: repository fragment cho truy vấn tùy chỉnh; lớp triển khai dùng hậu tố `Impl`.
- `entity`: ánh xạ các bảng MySQL thành Java entity.
- `dto.request` / `dto.response`: dữ liệu API nhận vào và trả ra.
- `config`: cấu hình Spring, CORS và WebSocket.
- `security`: xác thực, phân quyền và xử lý JWT.
- `exception`: xử lý lỗi tập trung.
- `mapper`: chuyển đổi giữa Entity và DTO.
- `enums`: các trạng thái cố định của hệ thống.
- `util`: tiện ích dùng chung.

`service.impl` phù hợp khi tách interface và implementation. `repository.custom` chỉ cần dùng khi query method thông thường chưa đáp ứng yêu cầu; Spring Data ghép custom fragment interface với lớp triển khai có hậu tố `Impl`.
