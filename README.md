# CineOne — Backend và Web Admin

Repository cung cấp REST API cho ứng dụng Android CineOne và giao diện quản trị Web Admin.

## Thành viên

| Họ và tên | MSSV | Vai trò |
|---|---|---|
| Trần Trí Tình | 23110341 | Nhóm trưởng |
| Trương Quang Điệp | 23110205 | Thành viên |

## Công nghệ

- Java 21, Spring Boot, Spring Security và Spring Data JPA.
- Spring MVC và Thymeleaf cho Web Admin.
- MySQL lưu dữ liệu nghiệp vụ.
- Firebase Firestore phục vụ giữ ghế và cập nhật trạng thái thời gian thực.
- Tích hợp Gemini, TMDB, payOS, Twilio Verify và Cloudinary.
- Docker, Cloudflare Workers và Containers.
- GitHub Actions cho CI/CD; Gitleaks để quét thông tin xác thực.

## Chức năng chính

- Quản lý phim, rạp, phòng chiếu, ghế, suất chiếu và F&B.
- Cung cấp API tài khoản, tìm kiếm, đặt vé, voucher và thanh toán.
- Hỗ trợ tìm kiếm bằng ngôn ngữ tự nhiên, hỏi đáp và tóm tắt đánh giá.
- Quản lý đơn vé, người dùng, ưu đãi, phản hồi và thống kê.
- Chuẩn hóa dữ liệu nguồn qua Adapter, lưu lịch sử đồng bộ.

Thông tin phim được khai thác từ TMDB. Dữ liệu rạp, suất chiếu, ghế và F&B của sáu hãng trong phạm vi đồ án được mô phỏng, không phải kết nối đặt vé thương mại chính thức.

## Cấu trúc repository

```text
.github/workflows/ci.yml   Workflow CI/CD
.mvn/wrapper/             Maven Wrapper
api/                      Các yêu cầu HTTP mẫu
src/main/java/            Mã nguồn Backend và Web Admin
src/main/resources/
  templates/              Giao diện Thymeleaf
  static/                 Tài nguyên giao diện
  mock/data_source/       Dữ liệu nguồn mô phỏng
src/test/java/            Kiểm thử và công cụ hỗ trợ
worker/index.js           Worker điều phối Cloudflare Container
worker/index.test.mjs      Kiểm thử Worker
.env.example              Danh sách biến cấu hình mẫu
.gitleaksignore           Ngoại lệ cho các phát hiện test đã rà soát
Dockerfile                Đóng gói ứng dụng Java
wrangler.jsonc            Cấu hình Cloudflare
```

## Chuẩn bị môi trường

- JDK 21.
- Git.
- MySQL cho môi trường phát triển.
- Docker Desktop để build image và chạy MySQL kiểm thử.
- Node.js phù hợp với Wrangler nếu triển khai từ máy cá nhân.

Repository có Maven Wrapper nên không bắt buộc cài Maven riêng.

Các lệnh dưới đây dùng PowerShell, chạy tại thư mục gốc repository.

## Cấu hình ứng dụng

### 1. Tạo cấu hình riêng trên máy

Chỉ sao chép khi chưa có `.env`:

```powershell
if (-not (Test-Path -LiteralPath .env)) {
    Copy-Item -LiteralPath .env.example -Destination .env
}
```

Điền thông tin thực tế vào `.env`. Những nhóm cấu hình được mô tả trong `.env.example` gồm:

| Nhóm | Biến hoặc tiền tố |
|---|---|
| MySQL phát triển | `DB_USERNAME`, `DB_PASSWORD` |
| MySQL Railway | `RAILWAY_DB_URL`, `RAILWAY_DB_USERNAME`, `RAILWAY_DB_PASSWORD` |
| JWT | `JWT_SECRET`, `JWT_EXPIRATION_MS` |
| Firebase Admin | `FIREBASE_SERVICE_ACCOUNT_BASE64` |
| Thanh toán | `PAYOS_CLIENT_ID`, `PAYOS_API_KEY`, `PAYOS_CHECKSUM_KEY` |
| Email | `spring.mail.*` |
| Gemini | `GEMINI_API_KEY`, `GEMINI_MODEL` |
| TMDB | `TMDB_ACCESS_TOKEN` |
| Twilio | `ACCOUNT_SID`, `AUTH_TOKEN`, `VERIFY_SERVICE_SID` |
| Cloudinary | `CLOUDINARY_*` |
| Đồng bộ nội bộ | `INTERNAL_SYNC_SECRET` |

`FIREBASE_SERVICE_ACCOUNT_BASE64` là Base64 của toàn bộ JSON service account. Base64 không phải mã hóa; giá trị này phải được bảo vệ như khóa riêng.

Không commit `.env`, `.env.cloudflare.json`, JSON service account hoặc mật khẩu tài khoản.

### 2. Chuẩn bị MySQL

Cấu hình phát triển mặc định trỏ tới database `cineone` trên MySQL cổng `3306`.

Ứng dụng dùng `spring.jpa.hibernate.ddl-auto=validate`, vì vậy cần có schema tương thích trước khi khởi chạy. Repository hiện chưa kèm script SQL khởi tạo đầy đủ; thành viên mới cần nhận schema hoặc bản sao dữ liệu phát triển từ nhóm.

Profile `railway` đọc kết nối từ các biến `RAILWAY_DB_*`.

### 3. Khởi chạy

```powershell
.\mvnw.cmd spring-boot:run
```

Trang đăng nhập Web Admin:

```text
http://localhost:8080/login
```

Các yêu cầu API mẫu nằm trong thư mục `api/`. Cần dùng token và dữ liệu của môi trường đang chạy khi thử các yêu cầu có xác thực.

## Tài khoản quản trị

Không cung cấp mật khẩu quản trị trong repository.

Tài khoản sử dụng được nhóm chia sẻ riêng. Admin có thể đổi mật khẩu tại trang Cài đặt của Web Admin.

`AdminCreatorTool` đọc thông tin từ biến môi trường, không chứa mật khẩu viết sẵn và không in mật khẩu ra log. Công cụ chỉ được bật khi `CINEONE_RUN_ADMIN_CREATOR=true`; không cần chạy lại nếu tài khoản đã tồn tại.

## Kiểm thử

### Kiểm thử Service

```powershell
.\mvnw.cmd test "-Dtest=BookingServiceTests,SeatHoldServiceTests,PaymentServiceTests"
```

### Kiểm thử đồng thời trên MySQL thật

Tạo MySQL kiểm thử riêng bằng Docker:

```powershell
docker run --name cineone-booking-test-db `
  -e MYSQL_ALLOW_EMPTY_PASSWORD=yes `
  -e MYSQL_DATABASE=cineone_booking_test `
  -p 127.0.0.1:3308:3306 `
  -d mysql:8.4
```

Nếu container này đã tồn tại và đang dừng, dùng:

```powershell
docker start cineone-booking-test-db
```

Kiểm tra MySQL sẵn sàng:

```powershell
docker exec cineone-booking-test-db mysqladmin ping -h 127.0.0.1 -u root
```

Chạy test đồng thời:

```powershell
.\mvnw.cmd test "-Dtest=BookingConcurrencyIntegrationTests" "-Dcineone.mysql.tests=true"
```

Test dùng MySQL tại `127.0.0.1:3308/cineone_booking_test`, tự tạo và dọn schema kiểm thử. Không đổi kết nối test sang database đang vận hành.

Test mô phỏng hai yêu cầu tạo đơn đồng thời của cùng người dùng, xác nhận chỉ một đơn và một dòng ghế được lưu. Firestore và VoucherService được giả lập trong test này.

### Chạy toàn bộ bộ test

Cần chuẩn bị cấu hình phát triển riêng cho các test tải toàn bộ ứng dụng, đồng thời giữ MySQL Docker kiểm thử đang chạy:

```powershell
.\mvnw.cmd test "-Dcineone.mysql.tests=true"
```

Không dùng cấu hình database đang vận hành để chạy kiểm thử phát triển.

Một số test Gemini chạy thật chỉ được bật khi có biến môi trường tương ứng; chúng có thể được báo là bỏ qua khi chưa bật.

### Điều kiện chạy test Backend và Firebase

Các nhóm test có yêu cầu môi trường khác nhau:

| Nhóm | Điều kiện chính |
|---|---|
| `BookingServiceTests`, `SeatHoldServiceTests`, `PaymentServiceTests` | Dùng Mockito để giả lập các phụ thuộc; không cần Firebase credentials thật cho ba lớp này |
| `BookingConcurrencyIntegrationTests` | Cần MySQL kiểm thử riêng tại cổng 3308 và `-Dcineone.mysql.tests=true`; SeatHoldService và VoucherService được giả lập |
| Test tải toàn bộ Spring bằng `@SpringBootTest` | Có thể khởi tạo FirebaseConfig nếu test không thay thế bean Firestore; dùng H2 không đồng nghĩa đã bỏ phụ thuộc cấu hình Firebase |
| Gemini live/manual | Chỉ chạy khi bật biến môi trường tương ứng và có cấu hình Gemini hợp lệ |

Ví dụ `CatalogControllerIntegrationTests` thay thế Firestore bằng
`@MockitoBean`, trong khi `CatalogApiControllerIntegrationTests` tải
Spring context mà không thay thế bean này.

#### Firebase cho các test cần khởi tạo FirebaseConfig

FirebaseConfig hỗ trợ hai cách, ưu tiên cách thứ nhất:

1. Biến `FIREBASE_SERVICE_ACCOUNT_BASE64` chứa Base64 của JSON service account.
2. Biến `FIREBASE_CREDENTIALS_PATH` trỏ tới file JSON bên ngoài repository.
   Nếu không khai báo đường dẫn, mặc định tìm `firebase-service-account.json`
   tại thư mục làm việc.

Ví dụ PowerShell cho cách dùng đường dẫn:

```powershell
$env:FIREBASE_CREDENTIALS_PATH = "C:\cineone-test-config\firebase-service-account.json"
Test-Path -LiteralPath $env:FIREBASE_CREDENTIALS_PATH
```

File phải là service account hợp lệ của môi trường kiểm thử, có quyền
phù hợp với thao tác cần chạy. Việc file tồn tại chưa bảo đảm credentials
hợp lệ hoặc đã đủ quyền.

Nếu `FIREBASE_SERVICE_ACCOUNT_BASE64` đã được khai báo trong môi trường
hoặc `.env`, giá trị đó được ưu tiên hơn đường dẫn file. Cần kiểm tra
cấu hình riêng trên máy khi gặp lỗi khởi tạo.

Không dùng khóa của môi trường đang vận hành để chạy test tùy tiện.
Không đưa JSON service account, Base64 credentials hoặc nội dung `.env`
vào repository, log hay thư mục minh chứng công khai.

#### Khi gặp lỗi ApplicationContext

Nếu log có thông báo không thể khởi tạo Firebase Firestore:

1. Tìm phần `Caused by` đầu tiên liên quan đến FirebaseConfig.
2. Kiểm tra nguồn credentials, đường dẫn và định dạng JSON/Base64.
3. Kiểm tra các cấu hình khác mà Spring context cần.
4. Chạy lại lớp test bị lỗi sau khi chuẩn bị môi trường.

Lỗi khởi tạo context có thể làm nhiều test cùng báo lỗi; không tự động
quy đổi chúng thành từng lỗi chức năng độc lập. Tuy nhiên, lượt chạy có
lỗi context chưa chứng minh toàn bộ test đã đạt.

Các test Gemini thật sử dụng:
- `CINEONE_GEMINI_LIVE_TEST=true`
- `CINEONE_GEMINI_MANUAL_TEST=true`
- `GEMINI_API_KEY` hợp lệ khi bật các test tương ứng.

Không bật các test gọi dịch vụ thật hoặc công cụ tạo tài khoản Admin
nếu chưa chủ động chuẩn bị môi trường cho chúng.

### Lưu log và báo cáo Surefire đầy đủ

Chuẩn bị cấu hình riêng và MySQL kiểm thử theo các mục trên.
Lệnh này xóa kết quả build cũ trong `target`, vì vậy sao lưu minh chứng
cần giữ trước khi chạy:

```powershell
$evidenceDir = Join-Path (Split-Path (Get-Location).Path -Parent) `
    ("CineOne-Backend-evidence-" + (Get-Date -Format "yyyyMMdd-HHmmss"))
New-Item -ItemType Directory -Path $evidenceDir | Out-Null

Get-Date -Format o | Set-Content "$evidenceDir\environment.txt"
git rev-parse HEAD | Add-Content "$evidenceDir\environment.txt"
git status --short | Add-Content "$evidenceDir\environment.txt"
java -version *>> "$evidenceDir\environment.txt"
.\mvnw.cmd --version *>> "$evidenceDir\environment.txt"

.\mvnw.cmd clean test "-Dcineone.mysql.tests=true" `
    *> "$evidenceDir\backend-test.log"
$testExitCode = $LASTEXITCODE
"ExitCode=$testExitCode" | Add-Content "$evidenceDir\environment.txt"

if (Test-Path .\target\surefire-reports) {
    Copy-Item .\target\surefire-reports `
        "$evidenceDir\surefire-reports" -Recurse
}

Get-Content "$evidenceDir\backend-test.log" -Tail 40
```

Giữ nguyên cả kết quả Fail, Error và Skipped trong hồ sơ.
Đối chiếu tổng kết Maven với các báo cáo Surefire; không coi ca bỏ qua
là ca đạt.

Số ca phụ thuộc SHA và điều kiện bật test. Không mặc định mọi lượt chạy
phải có 590 ca. Kết quả chạy mới được ghi riêng theo thời gian và SHA,
không dùng làm log gốc của lượt cũ.

Kiểm tra log và báo cáo trước khi chia sẻ. Không công khai credentials,
token, mật khẩu hoặc dữ liệu cá nhân xuất hiện trong kết quả.

### Kiểm thử Cloudflare Worker trên máy

Bộ test nằm tại `worker/index.test.mjs`, dùng test runner tích hợp Node.js.

Môi trường đã kiểm tra:
- Node.js 22.19.0.
- npm 11.6.0; npm không được dùng để chạy bộ test này.

Chạy tại thư mục gốc repository:

```powershell
node --version
npm.cmd --version
node --test worker/index.test.mjs
```

Không cần `npm install`, Wrangler, đăng nhập Cloudflare, Docker,
Backend đang chạy hoặc khóa Firebase cho bộ test này.

Test thay thế lớp DurableObject bằng lớp giả lập và mô phỏng storage,
Container cùng các phản hồi Backend. INTERNAL_SYNC_SECRET trong fixture
là giá trị thử nghiệm, không cần cung cấp secret thật.

Bộ test kiểm tra logic Worker trong môi trường giả lập; không thay thế
kiểm thử tích hợp trực tiếp trên Cloudflare.

#### Lưu minh chứng Worker

```powershell
$workerEvidenceDir = Join-Path (Split-Path (Get-Location).Path -Parent) `
    ("CineOne-Worker-evidence-" + (Get-Date -Format "yyyyMMdd-HHmmss"))
New-Item -ItemType Directory -Path $workerEvidenceDir | Out-Null

Get-Date -Format o | Set-Content "$workerEvidenceDir\environment.txt"
git rev-parse HEAD | Add-Content "$workerEvidenceDir\environment.txt"
git status --short | Add-Content "$workerEvidenceDir\environment.txt"
node --version | Add-Content "$workerEvidenceDir\environment.txt"
npm.cmd --version | Add-Content "$workerEvidenceDir\environment.txt"

node --test worker/index.test.mjs *> "$workerEvidenceDir\worker-test.log"
$workerExitCode = $LASTEXITCODE
"ExitCode=$workerExitCode" | Add-Content "$workerEvidenceDir\environment.txt"

Get-Content "$workerEvidenceDir\worker-test.log" -Tail 30
```

Nếu máy không nhận lệnh `node`, kiểm tra cài đặt Node.js và PATH,
sau đó mở lại PowerShell. Nếu nhận lệnh nhưng test lỗi, giữ nguyên
thông báo lỗi và đối chiếu phiên bản môi trường cùng SHA mã nguồn.

### Quét thông tin xác thực trong lịch sử Git

Sau khi cài Gitleaks:

```powershell
gitleaks git . --log-opts="--all" --redact --gitleaks-ignore-path .gitleaksignore
```

`.gitleaksignore` chỉ chứa hai fingerprint JWT mẫu trong lịch sử kiểm thử đã rà soát. Không bỏ qua toàn bộ file hoặc thư mục test.

Kết quả không có phát hiện nghĩa là không có phát hiện ngoài ngoại lệ đã khai báo trong phạm vi quét; không thay thế việc thu hồi khóa đã lộ.

## Build và triển khai thủ công

Build JAR sau khi đã hoàn tất kiểm thử:

```powershell
.\mvnw.cmd clean package "-DskipTests"
```

Kiểm tra JAR không chứa các file bí mật:

```powershell
jar tf .\target\cineone-admin-0.0.1-SNAPSHOT.jar |
    Select-String '(^|/)\.env($|\.)|firebase-service-account.*\.json$'
```

Nếu không có kết quả khớp, mở Docker Desktop và triển khai:

```powershell
npx wrangler deploy
```

Khi cần đồng thời cập nhật khóa ứng dụng từ file riêng trên máy:

```powershell
npx wrangler deploy --secrets-file .env.cloudflare.json
```

Không đưa `.env.cloudflare.json` vào repository.

## CI/CD

Workflow nằm tại `.github/workflows/ci.yml`.

### Khi chạy trên nhánh hoặc pull request

1. Quét lịch sử Git bằng Gitleaks.
2. Khởi tạo MySQL kiểm thử tạm thời.
3. Chạy bốn nhóm test về đặt vé, giữ ghế và thanh toán.
4. Đóng gói JAR.
5. Kiểm tra JAR không chứa `.env` hoặc JSON service account.
6. Build Docker image.
7. Lưu báo cáo kiểm thử và JAR dưới dạng GitHub Actions artifacts.

Phạm vi CI hiện tại là 49 test của:

- `BookingServiceTests`
- `SeatHoldServiceTests`
- `PaymentServiceTests`
- `BookingConcurrencyIntegrationTests`

CI chưa chạy toàn bộ bộ test của repository.

### Khi chạy trên main

Sau khi hai job kiểm tra thành công, job deploy:

1. Tải JAR đã kiểm thử của cùng lượt chạy.
2. Dùng Wrangler triển khai Worker và Container.
3. Kiểm tra HTTP trang `/login` sau triển khai.

Pull request và các nhánh khác không chạy job deploy. Có thể chạy workflow thủ công trên `main`.

Kiểm tra HTTP trang đăng nhập chỉ xác nhận khả năng truy cập trang đó, không thay thế kiểm thử toàn bộ luồng đặt vé và thanh toán.

### GitHub Secrets cần thiết

Thiết lập tại Settings → Secrets and variables → Actions:

| Secret | Mục đích |
|---|---|
| `CLOUDFLARE_API_TOKEN` | Cấp quyền triển khai Worker và Container |
| `CLOUDFLARE_ACCOUNT_ID` | Xác định account Cloudflare |

Các khóa ứng dụng tiếp tục lưu trong Cloudflare Worker Secrets. Pipeline không sử dụng file `.env` trên máy cá nhân.

Xem kết quả từng lượt chạy tại tab Actions. Chỉ xem CI/CD đã hoạt động thành công khi các job tương ứng có kết quả đạt trên GitHub.

## Quy trình đóng góp

1. Cập nhật `main`.
2. Tạo nhánh cho thay đổi.
3. Sửa mã nguồn và chạy các kiểm thử liên quan.
4. Commit, push nhánh và tạo pull request.
5. Thành viên còn lại review; kiểm tra kết quả CI trước khi merge.
6. Khi merge vào `main`, theo dõi job deploy và kiểm tra ứng dụng.

Không đưa khóa thật hoặc mật khẩu vào mã nguồn, ví dụ API, mô tả pull request hoặc log.
