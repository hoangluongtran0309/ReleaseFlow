# Vận hành

Chạy ReleaseFlow, theo dõi nó, và cài đặt một phiên bản đã phát hành. Mọi biến được liệt kê
trong [Cấu hình](configuration.md).

## Chạy bằng Docker Compose {#run-with-docker-compose}

`docker-compose.demo.yml` build image của ứng dụng từ bản checkout này và chạy nó cùng
PostgreSQL 17, Prometheus và Grafana để đánh giá trên máy cục bộ; đây không phải một hệ thống
triển khai production. [Chạy demo stack](getting-started.md#run-the-demo-stack) hướng dẫn cách
khởi động nó, còn [Quickstart](getting-started.md#quickstart) chạy một phiên bản đã phát hành
mà không phải build.

Compose từ chối khởi động cho tới khi `RELEASEFLOW_DB_PASSWORD`,
`RELEASEFLOW_CREDENTIAL_MASTER_KEY` và `RELEASEFLOW_GRAFANA_PASSWORD` được đặt. Ứng dụng lắng
nghe trên `http://127.0.0.1:8080` (đổi bằng `RELEASEFLOW_HTTP_PORT`), dashboard vận hành trên
`http://127.0.0.1:3000` và Prometheus trên `http://127.0.0.1:9090`. Cổng cơ sở dữ liệu và cổng
quản trị không được mở ra ngoài. Container chạy với UID `65534`, và health check của nó gọi cổng
quản trị. `docker compose -f docker-compose.demo.yml down --volumes` xoá dữ liệu demo.

## Health và số liệu {#health-and-metrics}

Actuator trả lời trên cổng riêng của nó — mặc định là 8081 trên loopback, đặt bằng
`RELEASEFLOW_MANAGEMENT_PORT` và `RELEASEFLOW_MANAGEMENT_ADDRESS` — và chỉ phục vụ đúng hai thứ
ở đó: `GET /actuator/health`, không kèm chi tiết từng thành phần, và `GET /actuator/prometheus`.
Mọi thứ khác đều bị từ chối, và cổng của ứng dụng không phục vụ thứ nào trong số đó. Giữ cổng này
ở chế độ riêng tư; nó không phải endpoint của sản phẩm.

Bốn số liệu trả lời các câu hỏi vận hành, và mọi label đều lấy từ một tập hữu hạn:

| Số liệu | Label | Trả lời câu hỏi gì |
| --- | --- | --- |
| `releaseflow_classification_completed_total` | `needs_human_review` | Bao nhiêu thay đổi đã được phân loại, và bao nhiêu trong số đó vẫn cần một người |
| `releaseflow_classification_collect_to_complete_seconds` | — | Một thay đổi chờ bao lâu từ lúc đến tới lúc được phân loại |
| `releaseflow_classification_provider_requests_total` | `provider`, `outcome` | AI từ chối hoặc trả về thứ không đọc được thường xuyên tới mức nào |
| `releaseflow_automation_action_executions_total` | `trigger`, `outcome` | Các lần gửi kết thúc ra sao, với không rõ kết quả được tách riêng khỏi thất bại; `trigger` là `release_published`, `manual`, `scheduled_cron`, `upcoming_release_reminder`, `external_webhook` hoặc `correction` |

**Không label nào mang Organization, Project, release, quy tắc, lần chạy, action, model, tham
chiếu bên ngoài hay nội dung lỗi.** Số liệu là góc nhìn trên toàn hệ thống triển khai; một câu hỏi
về riêng một Organization là tính năng của sản phẩm, không phải một label. Mọi chuỗi số liệu đều
tồn tại từ lúc khởi động với giá trị 0, nên một panel hiển thị 0 thay vì "no data".

Demo stack tạo sẵn dashboard *ReleaseFlow Operations* trong Grafana với bảy panel: thay đổi cần
người review, thông lượng phân loại, thời gian từ lúc một thay đổi đến tới lúc được phân loại, tỉ
lệ lỗi của nhà cung cấp AI, tỉ lệ action thất bại theo trigger, các lần gửi không ai xác nhận
được, và Prometheus có kết nối được tới ứng dụng hay không. Prometheus giữ lịch sử bảy ngày. Cảnh
báo, lưu trữ bền vững, chính sách lưu giữ dữ liệu và kiểm soát truy cập là phần việc của một hệ
thống triển khai thật. Xem [ADR-0026](adr/0026-deployment-observability.md).

![Dashboard ReleaseFlow Operations trong Grafana, trong 24 giờ](assets/operations/o-1-grafana.webp)

## Container image {#container-image}

`Dockerfile` build JAR trong một stage JDK rồi chép nó vào một image Temurin 21 JRE chạy với
UID/GID `65534`; health check của nó gọi cổng quản trị. Build riêng image bằng `docker build .`.
Image đọc cùng các biến môi trường `RELEASEFLOW_*` như `./mvnw spring-boot:run`, và cần một cơ
sở dữ liệu PostgreSQL mà nó kết nối được. Phục vụ nó sau HTTPS, đặt
`RELEASEFLOW_SESSION_COOKIE_SECURE=true` và đặt `RELEASEFLOW_PUBLIC_BASE_URL` là địa chỉ công
khai.

## Triển khai production {#deploying-to-production}

Quickstart và demo stack chạy trên một máy để đánh giá. Một hệ thống mà người khác dựa vào cần
những thứ dưới đây, và ReleaseFlow không tự cung cấp thứ nào trong số đó.

**HTTPS và reverse proxy.** Kết thúc TLS ở một reverse proxy đặt trước cổng của ứng dụng và đặt:

```bash
RELEASEFLOW_PUBLIC_BASE_URL=https://releaseflow.example.com
RELEASEFLOW_SESSION_COOKIE_SECURE=true
SERVER_REQUEST_HEADER_FORWARDED_STRATEGY=web-server
```

Cấu hình proxy ghi đè `X-Forwarded-Proto` và `X-Forwarded-Host` bằng giao thức và tên
máy chủ công khai. Tomcat dùng chúng để đánh dấu cookie là `Secure` và cho mọi địa chỉ
tuyệt đối nó tạo ra. Redirect là tương đối, nên trình duyệt hiểu chúng theo địa chỉ công
khai. Triển khai ReleaseFlow tại đường dẫn gốc của địa chỉ này: ReleaseFlow không hỗ trợ
triển khai dưới một đường dẫn con bằng `X-Forwarded-Prefix`.

Theo mặc định, Tomcat tin cậy proxy ở địa chỉ mạng riêng và loopback. Nếu proxy chạy
ở nơi khác, cấu hình `SERVER_TOMCAT_REMOTEIP_INTERNAL_PROXIES` cho địa chỉ của proxy.
Với Compose, thêm biến cấu hình forwarded header vào `environment` của service `app`.
Biến cũ `SERVER_FORWARD_HEADERS_STRATEGY` đã bị deprecated nhưng vẫn hoạt động và không ghi
cảnh báo nào vào log, nên hãy chuyển sang tên mới ngay: bỏ biến cũ trước khi đặt biến thay
thế, vì ứng dụng dừng khi khởi động nếu cả hai biến cùng được đặt.

**Những gì internet truy cập được.** Nhà cung cấp cần `/webhooks/`, và người đọc ẩn danh cần
`/changelog/` nếu bạn publish changelog công khai. Người trong nhóm cần phần còn lại, phần này có
thể nằm sau VPN hoặc danh sách IP cho phép. Sau khi Organization của bạn đã được tạo, chặn
`/register` và `POST /api/registrations` ở proxy, vì [đăng ký luôn mở](workspace.md#registration).
Không bao giờ định tuyến cổng quản trị qua proxy.

**Bộ nhớ đệm.** Các trang và API trả lời `Cache-Control: no-store`; đừng bao giờ cache chúng ở
proxy, dù mặc định của proxy là gì. Changelog công khai tự đặt thời hạn của nó, năm phút cho các
trang và một ngày cho một bản sửa trước đó, và một bộ nhớ đệm phía trước có thể giữ chúng chừng ấy.
Mỗi stylesheet, script và hình ảnh mà một trang liên kết nằm dưới `/css/`, `/js/`, `/svg/` hoặc
`/webjars/` ở một URL mang hash nội dung của nó, như `/css/application-3f2a….css`, và trả lời
`Cache-Control: max-age=31536000, public, immutable`: proxy hay CDN có thể giữ nó bao lâu tùy ý,
vì một tệp đã đổi sẽ có URL mới. Hãy chuyển `Cache-Control` đi đúng như ReleaseFlow gửi. Cùng
đường dẫn đó mà không có hash vẫn trả lời, với `no-store`, và một trang được cache trước khi nâng
cấp, nêu một hash mà phiên bản mới không còn, cũng vậy: nó nhận tệp hiện tại, nên một trang đã
cache không bao giờ mất kiểu dáng. Một dấu gạch chéo ở cuối trả lời như chính đường dẫn đó khi
không có nó, như trước nay vẫn vậy; mọi thứ khác dưới các đường dẫn đó là `404`.

**Webhook.** ReleaseFlow cũng không giới hạn tần suất yêu cầu đến: một request webhook chỉ bị
giới hạn bởi giới hạn body 1 MiB, được kiểm tra trước tiên. Một lần gửi bị từ chối tới đường dẫn
của một nguồn đã biết được đếm trên trang của nguồn, gộp lại thành khoảng một lần cập nhật dòng
mỗi nguồn mỗi giây dù có bao nhiêu lần gửi
([ADR-0042](adr/0042-source-lifecycle-and-health.md)), nhưng mỗi lần vẫn tốn một lần tra cứu và một
lần kiểm tra chữ ký. Nếu dự kiến có lượng lớn, giới hạn `/webhooks/**` ở proxy.

**Đăng nhập.** ReleaseFlow không giới hạn số lần đăng nhập sai, nên giới hạn tần suất
`POST /login` ở proxy. Phiên đăng nhập nằm trong bộ nhớ của ứng dụng: khởi động lại sẽ đăng xuất
mọi người.

**Một instance.** Các worker nền nhận việc bằng `FOR UPDATE SKIP LOCKED` và được viết để chạy
trong mọi instance ([ADR-0008](adr/0008-durable-change-processing.md)), nhưng phiên đăng nhập
không được chia sẻ giữa các instance và CI không chạy nhiều hơn một instance. Chỉ chạy một
instance, trừ khi bạn đã tự kiểm thử nhiều instance sau sticky session.

**Worker nền.** Mỗi worker nền chạy trên một luồng lập lịch riêng, nên một lần gửi đang chờ một
nơi nhận chậm hay một lần import dài không bao giờ làm các worker khác phải chờ. Mỗi worker vẫn
nhận việc của chính nó lần lượt từng việc: một lần gửi bị giữ làm các lần gửi sau nó phải chờ
cho tới khi timeout của nó kết thúc nó.

**Cơ sở dữ liệu.** Mọi bài test và cả hai stack Compose đều chạy PostgreSQL 17. Cấp cho
ReleaseFlow một cơ sở dữ liệu riêng, do chính user mà nó kết nối sở hữu: Flyway tạo bảng,
ràng buộc và trigger khi ứng dụng khởi động.

**Sao lưu.** Sao lưu cơ sở dữ liệu cùng với `RELEASEFLOW_CREDENTIAL_MASTER_KEY`, và cất chúng ở
hai nơi khác nhau. Một cơ sở dữ liệu được khôi phục mà thiếu key vẫn khởi động được, nhưng mọi
secret đã lưu đều không đọc được. Access token và secret của action có thể nhập lại. Webhook
secret của một nguồn khiến mọi lần gửi tới nguồn đó bị từ chối với
`401 webhook_signature_invalid`, và log ghi `Could not decrypt the webhook secret of source …`,
cho tới khi nó được [đổi](sources.md#rotate-a-webhook-secret) và secret mới được đưa cho nhà cung
cấp. Khôi phục toàn bộ bản dump vào một cơ sở dữ
liệu trống:

```bash
pg_dump --format=custom --file=releaseflow.dump releaseflow
createdb restored && pg_restore --dbname=restored --no-owner releaseflow.dump
```

`pg_restore` tạo các trigger đóng băng release đã publish sau khi đã nạp xong dữ liệu. Chỉ khôi
phục dữ liệu vào một cơ sở dữ liệu mà ứng dụng đã migrate sẵn sẽ bị chính các trigger đó từ chối
với mọi release đã qua bước nháp.

**Nâng cấp.** Một phiên bản mới hơn migrate schema lên khi khởi động, và không migration nào có
thể hoàn tác. Sao lưu trước; quay lại nghĩa là khôi phục bản sao lưu đó với phiên bản cũ, không
bao giờ chạy phiên bản cũ trên cơ sở dữ liệu đã được migrate.

### Nâng cấp lên 1.6.0 {#upgrading-to-160}

Sao lưu, dừng phiên bản cũ, rồi khởi động 1.6.0 theo cách [Nâng cấp lên 1.5.0](#upgrading-to-150) mô
tả. Nếu bạn nâng cấp từ 1.4.x, mọi điều trong phần đó cũng áp dụng.

1.6.0 thêm ba migration. **`V48`** làm thay đổi những gì release note của bạn in ra. Audience mà một
thay đổi chỉ cần nêu ngắn gọn (`brief`) giờ cũng đọc được bước chuyển đổi của nó, và audience mẫu
người dùng cuối in cả bước chỉ áp dụng cho một số người đọc, dưới nhãn **Nếu áp dụng cho bạn**
([ADR-0035](adr/0035-evidence-bound-notes-and-audience-relevance.md#amendment-2026-12-25-a-step-is-printed-whatever-the-relevance)).

- **Những gì được thay.** Template của một audience mẫu (`operator`, `contributor`, `end_user`,
  `support`), và từng template theo ngôn ngữ của nó, khi nội dung đúng y nguyên template đi kèm từ
  1.1.0 đến 1.5.1. Audience mẫu đã ngừng dùng cũng được thay. Tên, ý định và phần cuối giữ nguyên.
- **Những gì giữ nguyên.** Template khác dù chỉ một ký tự, template từ 1.0.x, và template của mọi
  audience tự tạo, kể cả khi giống hệt một audience mẫu.
- **Nó không phân biệt được template bạn chưa từng mở với template bạn đã đọc và cố ý giữ.** Nếu muốn
  giữ một audience mẫu như cũ, hãy chép lại template của nó trước khi nâng cấp, rồi ghi nội dung cũ trở
  lại trên trang Audience. Sẽ không có gì thay nó lần nữa.
- **Audience bạn đã thêm trên trang Audience giữ một template không in bước nào**, nếu chúng vẫn dùng
  template mà trang đó cho sẵn. Với template tự tạo và template đã sửa, bạn cần tự chuyển các dòng in
  bước: [Nâng cấp template của audience tự tạo](release-notes.md#upgrading-custom-audience-templates)
  chỉ ra các dòng đó.
- **Note giữ template mà nó được duyệt cùng**, dù đã publish hay chưa. Để một release đã duyệt dùng
  template mới, hãy đưa nó về bản nháp rồi duyệt lại; việc đó bỏ các quyết định và mọi note đã sửa của
  nó.

**`V49`** thêm các cột trống để ghi lại [liên kết do Notion tự thêm](automation.md#the-links-notion-adds)
vào một trang ra sao; 1.6.0 gỡ chúng sau khi gửi hoặc sửa trang. Việc gỡ cần quyền **Read content** và
**Update content** của integration Notion. Thiếu chúng, trang vẫn được gửi như trước, các liên kết còn
lại, và lần chạy nói rõ điều đó. Các trang đã có trong Notion không bị đụng tới.

**`V50`** thêm một bảng trống cho các lần
[kiểm tra thuật ngữ](release-notes.md#terms-translated-more-than-one-way). Khi có cấu hình nhà cung cấp
AI, trang của một release đã duyệt hoặc đã publish cho quản trị viên yêu cầu một lần kiểm tra, gửi các
văn bản mà note in ra cùng bản dịch của chúng tới nhà cung cấp đó. Không có gì được gửi cho đến khi có
người yêu cầu.

**Mọi request phân loại tới AI đều thay đổi.** AI giờ trích một đoạn của thay đổi cho mỗi narrative, được
dặn xét cờ phá vỡ tương thích và cờ bảo mật theo những gì đã có trước thay đổi, và câu trả lời có giới hạn
16.000 token. Vì vậy câu trả lời
dài hơn một chút, và có thể có nhiều thay đổi cần review hơn. Những thay đổi đã phân loại không được hỏi lại
([Phân loại và tóm tắt bằng AI](changes.md#ai-classification-and-summaries)).

Không request nào tới DeepL thay đổi. Có một cấu hình mới, không bắt buộc:
`RELEASEFLOW_TERM_CHECK_MAX_INPUT_TOKENS`, mặc định `40000`, là lần kiểm tra lớn nhất mà quản trị viên
được yêu cầu. Quay lại 1.5.x cần bản sao lưu đã tạo trước khi nâng cấp.

### Nâng cấp lên 1.5.0 {#upgrading-to-150}

1. Sao lưu cơ sở dữ liệu cùng với `RELEASEFLOW_CREDENTIAL_MASTER_KEY`, như phần
   [Sao lưu](#deploying-to-production) hướng dẫn.
2. Dừng 1.4.x. Không bao giờ chạy 1.4.x và 1.5.0 trên cùng một cơ sở dữ liệu.
3. Khởi động 1.5.0, theo cách [Quickstart](getting-started.md#quickstart) nâng cấp hoặc bằng image
   của bản triển khai của bạn; nó migrate cơ sở dữ liệu trước khi phục vụ bất cứ thứ gì.
4. Kiểm tra `/actuator/health` trên cổng quản lý trả về `UP`
   ([Health và số liệu](#health-and-metrics)).

1.5.0 thêm ba migration, từ `V45` đến `V47`:

- **`V45`** tạo lịch sử của mọi lần [review](changes.md#human-review) và chép vào đó một mục cho
  mỗi thay đổi đã được review trước khi nâng cấp, nên càng nhiều thay đổi đã được review thì nó
  chạy càng lâu. Mục đó chỉ là lần review gần nhất của thay đổi: các lần review trước đó không
  được khôi phục, và mục đó không chứa quyết định nào trong release. Nó cũng thêm một trigger từ
  chối commit một lần review không có mục lịch sử của nó.
- **`V46`** và **`V47`** thêm các cột trống: SHA-256 của mỗi nội dung mà một action GitHub Release
  gửi đi, và những từ mà một note tiếng Việt có thể đã để ở ngôn ngữ khác. Không cột nào được điền
  cho dữ liệu có từ trước.

Để đo trước thời gian các migration chạy trên dữ liệu của bạn, hãy khôi phục bản sao lưu vào một cơ
sở dữ liệu riêng và chạy 1.5.0 trên đó, trong một mạng không tới được nơi nào khác, chẳng hạn một
mạng Docker được đánh dấu `internal`. Bản sao đó giữ credential thật của bạn, và các worker chạy
nền khởi động cùng nó: chúng sẽ xử lý các thay đổi đang chờ với nguồn và nhà cung cấp AI của bạn,
chạy các lần nhập và lần đọc Jira đã tới hạn, đọc các issue được liên kết, dịch bằng DeepL, chạy
các lần gửi đang chờ, và cho mỗi lịch đã tới hạn lần chạy bù của nó.

**Quay lại 1.4.x** cần bản sao lưu đã tạo trước khi nâng cấp. Dừng 1.5.0, khôi phục bản sao lưu
vào một cơ sở dữ liệu trống, rồi khởi động 1.4.x với cùng `RELEASEFLOW_CREDENTIAL_MASTER_KEY`.
Mọi thứ được ghi sau bản sao lưu sẽ mất. Việc khôi phục không thu lại những gì 1.5.0 đã publish
hay gửi đi, và cơ sở dữ liệu vừa khôi phục không biết về chúng, nên một lần gửi còn đang chờ
trong bản sao lưu có thể được gửi lần thứ hai.

Đừng khởi động 1.4.x trên cơ sở dữ liệu đã nâng cấp. Nó vẫn khởi động được, chỉ có một cảnh báo
của Flyway trong log, nhưng các việc sau đều thất bại: review một thay đổi, quyết định một thay
đổi trong release, gộp một thay đổi tracker làm thay đổi mã nhận thêm cờ, và sửa một note tiếng
Việt mà 1.5.0 đã kiểm tra. Trang lỗi mời thử lại mà không nói lý do, và thử lại vẫn thất bại như
vậy. Không có gì được lưu dở dang.

**Cấu hình.** Không có biến nào mới hay đổi tên. Hai biến bao quát rộng hơn một chút:

- `RELEASEFLOW_AUTOMATION_TIMEOUT` giờ giới hạn cả việc gửi email, và một kết nối phải mở được
  trong một nửa thời gian đó. Trước đây, một mail server ngừng trả lời giữ worker lại cho tới khi
  chính server bỏ cuộc.
- `RELEASEFLOW_GITHUB_TIMEOUT` cũng chỉ cho một kết nối tới GitHub một nửa thời gian của nó để mở.

**Những gì người dùng và bên gọi API thấy thay đổi.**

- Một action có request chưa bao giờ tới được đích kết thúc ở `FAILED` với
  `destination_unreachable` thay vì `UNKNOWN`, và chạy lại được mà không cần xác nhận gửi trùng.
- Đề xuất gửi bản sửa không còn trả `LATER` hay `ONLY_SKIPPED`. Mỗi mục của nó có `kind`, là
  `CORRECTION` hoặc `FIRST_DELIVERY`, và một action mà không gì trong release liên quan tới là
  `NOTHING_FOR_AUDIENCE`. Hãy sửa bên gọi nào so khớp một trong hai giá trị cũ trước khi nâng cấp.
- Mọi `ETag` của changelog công khai giờ phụ thuộc vào bản build, nên nó đổi một lần mỗi khi một
  bản build mới được triển khai, bắt đầu từ 1.5.0, và cache phía trước xác thực lại mỗi trang một
  lần.
- [Gửi một bản sửa](automation.md#delivering-a-correction) cần nhiều quyền hơn publish: API token
  có scope của Confluence cần thêm `read:page:confluence`, và integration của Notion cần thêm
  capability **Read content** và **Update content**. Bật một rule không kiểm tra quyền nào trong số
  đó. Thiếu chúng, bản sửa thất bại với `confluence_rejected` hoặc `notion_rejected` trước khi ghi
  bất cứ thứ gì, nên trang đã publish vẫn giữ nguyên; hãy cấp quyền rồi chạy lại run đó. Việc gửi
  khi publish không cần quyền gì mới.

### Nâng cấp khi dùng model suy luận {#upgrading-with-a-reasoning-model}

Từ 1.1.0, mọi request phân loại dùng cùng một temperature, là `0` trừ khi
`RELEASEFLOW_AI_TEMPERATURE` đặt giá trị khác
([ADR-0035](adr/0035-evidence-bound-notes-and-audience-relevance.md),
[ADR-0038](adr/0038-configurable-ai-temperature.md)); 1.0 không gửi temperature. Model chỉ nhận
temperature mặc định từ chối request có ghi temperature: các model suy luận của OpenAI,
như o4-mini và `gpt-6-luna`, đều như vậy, và các model Claude ra mắt sau Opus 4.6 cũng thế
cho đến khi request tới Anthropic thôi gửi temperature (xem [Nâng cấp khi dùng Anthropic](#upgrading-with-anthropic)).

**Không cần làm gì.** Khi nhà cung cấp từ chối temperature, ReleaseFlow gửi lại đúng request đó
một lần nữa nhưng không có temperature, và không gửi temperature trong mọi request sau đó cho đến
khi khởi động lại ([ADR-0039](adr/0039-ai-temperature-fallback.md)). Log ghi điều này một lần:

```text
OpenAI model o4-mini refused the temperature, so requests leave it out until ReleaseFlow restarts. Set RELEASEFLOW_AI_TEMPERATURE=default to avoid the first refusal.
```

Mỗi lần khởi động tốn một request bị từ chối. Để bỏ qua request đó, đặt:

```bash
RELEASEFLOW_AI_TEMPERATURE=default
```

Khi đó request không gửi temperature ngay từ request đầu tiên, như mọi request trước đây. Với
Docker Compose, đặt biến này trong file `.env` cạnh file Compose, file này sẽ chuyển nó vào ứng
dụng, và gửi `0` khi biến không được đặt. Bản triển khai có model nhận temperature thì gửi `0`
và không gặp lần từ chối nào.

### Chuyển sang một model OpenAI khác {#moving-to-another-openai-model}

OpenAI ngừng dần các model cũ. GPT-4.1, GPT-4.1 mini, GPT-4o và GPT-4o mini ngừng hoạt động ngày
14 tháng 1 năm 2027, và OpenAI khuyên dùng `gpt-6-luna` thay thế; xem
[trang ngừng cung cấp của OpenAI](https://developers.openai.com/api/docs/deprecations).
ReleaseFlow không bao giờ tự đổi model. Khi model không còn, mỗi thay đổi mới giữ kết quả của quy
tắc, được đánh dấu **Phân loại bằng AI thất bại** và chờ review.

Trước ngày đó, hãy đặt model mới rồi khởi động lại ReleaseFlow:

```bash
RELEASEFLOW_OPENAI_MODEL=gpt-6-luna
RELEASEFLOW_AI_TEMPERATURE=default
```

Với Docker Compose, sửa cả hai dòng trong file `.env` cạnh file Compose, thay giá trị cũ nếu đã
có, rồi chạy lại `bash quickstart.sh` nếu dùng bộ quickstart, hoặc lệnh `docker compose up -d` bạn
vẫn dùng. Chỉ `docker compose restart` thì chưa đủ: lệnh đó giữ nguyên giá trị cũ.

`gpt-6-luna` từ chối temperature `0` mà ReleaseFlow gửi theo mặc định. Không có dòng thứ hai thì
vẫn chạy được, nhưng mỗi lần khởi động tốn một request bị từ chối và một cảnh báo trong log.

- Các thay đổi đã phân loại và các note đã publish vẫn giữ nguyên.
- Thay đổi bị thất bại trong lúc model không dùng được có thể gửi lại bằng **Thử lại bằng AI**
  trong Hộp thay đổi, miễn là chưa ai review nó.
- Model khác diễn đạt khác đi và có thể đưa nhiều thay đổi hơn vào review. Hãy đọc kỹ hơn các
  note của release đầu tiên.

### Nâng cấp khi dùng Anthropic {#upgrading-with-anthropic}

Từ 1.3.0, ReleaseFlow gọi Claude với phiên bản API `2026-10-21` của Anthropic, vốn không nhận
temperature ([ADR-0045](adr/0045-anthropic-api-version-2026-10-21.md)). Với bản triển khai có
`RELEASEFLOW_AI_PROVIDER=anthropic`:

- **Không cần đổi cấu hình nào.** Request không mang temperature, dù
  `RELEASEFLOW_AI_TEMPERATURE` đặt gì. Một số khác `0` được ghi một cảnh báo khi khởi động và có
  thể bỏ đi:

  ```text
  RELEASEFLOW_AI_TEMPERATURE is ignored for anthropic: Anthropic API version 2026-10-21 takes no temperature, so Claude samples with its default. Remove the setting to silence this warning.
  ```

- **Với Claude 4.7 trở về sau, việc phân loại vẫn như trước.** Request đầu tiên sau mỗi lần khởi
  động không còn bị từ chối vì temperature, nên cảnh báo đi kèm cũng không còn.
- **Với Claude 4.6 trở về trước** (như Sonnet 4.6, Opus 4.6 hoặc Haiku 4.5), việc phân loại chạy ở
  temperature mặc định của model, `1.0`, thay vì `0`, nên các note dao động giữa các lần chạy
  nhiều hơn ở 1.2: một thay đổi được phân loại lại có thể được viết khác đi, hoặc, khi bằng chứng
  còn mỏng, nhận Category khác. Không cấu hình nào đưa `0` trở lại với Anthropic; OpenAI và
  DeepSeek vẫn nhận giá trị này. Quy tắc, Review bắt buộc và một request cho mỗi thay đổi không
  đổi.
- **API key được gửi trong `Authorization: Bearer <key>`** thay vì `x-api-key`, kèm
  `anthropic-version: 2026-10-21`. Proxy hoặc gateway ở `RELEASEFLOW_ANTHROPIC_BASE_URL` đọc hoặc
  đặt `x-api-key`, hoặc kiểm tra `anthropic-version`, phải chấp nhận các header này trước khi nâng
  cấp; gateway chuyển tiếp tới Amazon Bedrock chỉ nhận `2026-10-21` với Claude 4.7 trở về sau.
  Bản thân Claude API nhận cả hai header.

SDK của Anthropic trong JAR và image giờ theo Apache License 2.0 thay vì MIT. SDK không kèm file
`NOTICE`, và các file giấy phép của nó vẫn nằm trong các jar của nó.

### Nâng cấp lên phiên bản có bảng thuật ngữ {#upgrading-to-the-glossary}

Phiên bản thêm [bảng thuật ngữ](release-notes.md#glossary) (Flyway `V33`) không thay đổi gì cho
đến khi quản trị viên thêm thuật ngữ: Organization chưa có bảng thuật ngữ gửi DeepL đúng những yêu
cầu như trước, và không note nào bị dịch lại. Để giữ thuật ngữ sau khi nâng cấp:

1. Mở **Bảng thuật ngữ**, chọn những thuật ngữ gợi ý mà người đọc của bạn giữ bằng tiếng Anh, và
   thêm những thuật ngữ khác, mỗi mục viết đúng như cần hiển thị. Thêm bản dịch cố định cho thuật
   ngữ luôn phải dịch thành cùng một cụm từ trong một ngôn ngữ.
2. Đưa một release đã duyệt về nháp rồi duyệt lại, hoặc duyệt release tiếp theo: bản dịch tạo từ
   lúc đó dùng bảng thuật ngữ. Note đã publish không bao giờ thay đổi.
3. Xem trang release: mỗi ngôn ngữ cho biết bảng thuật ngữ có ở trạng thái **Đã gửi kèm mọi bản
   dịch** hay không. Trạng thái đó nghĩa là DeepL đã nhận bảng thuật ngữ, không phải mọi thuật ngữ
   đều được giữ, nên đọc lại note, và thêm cụm mà DeepL đã dịch, như `container images`, thành một
   thuật ngữ giữ nguyên riêng.

**Với DeepL API Free, chỉ một Organization dùng được bảng thuật ngữ.** ReleaseFlow dùng một
glossary của DeepL cho mỗi Organization, và tài khoản API Free chỉ có số glossary mà gói cho phép:
là một khi được thử. Organization đồng bộ đầu tiên dùng nó; lần đồng bộ của mọi Organization khác
thất bại với `quota_exceeded` và note của chúng được dịch mà không có bảng thuật ngữ, như trang
release và trang Bảng thuật ngữ của chúng cho biết. Một bản cài đặt phục vụ nhiều Organization có
bảng thuật ngữ cần gói DeepL có đủ số glossary đó. Glossary do công cụ khác tạo trong tài khoản
cũng chiếm một chỗ.

## Artifact đã phát hành {#published-artifacts}

Đây là các bản phát hành của chính ReleaseFlow, khác với những release mà nó viết release note,
được liệt kê trên [trang Releases](https://github.com/hoangluongtran0309/ReleaseFlow/releases).
Phần này mô tả những gì workflow `Release` publish cho mỗi tag.

Một bản phát hành là một tag, và tag chính là phiên bản: `pom.xml` chỉ giữ giá trị giữ chỗ
`0.0.0-SNAPSHOT` trong `${revision}`, và workflow `Release` build commit được tag với
`-Drevision=<version>`. Push `v<version>` sẽ chạy workflow đó; workflow từ chối một tag không
phải tổ tiên của `main`, hoặc một tag mà `CHANGELOG.md` không có mục kèm ngày tương ứng — nên một
tag nhầm sẽ thất bại thay vì được phát hành. Sau đó nó chạy lại toàn bộ bộ test, kiểm tra JAR có
mang đúng phiên bản, build và quét image, rồi publish:

- `releaseflow-<version>.jar`, JAR chạy được;
- `releaseflow-<version>-sbom.cdx.json`, SBOM CycloneDX của image, liệt kê cùng lúc các phụ thuộc
  Java và các gói của base image;
- `compose.yaml` và `quickstart.sh`, bộ [Quickstart](getting-started.md#quickstart), với image
  được ghim theo digest mà bản phát hành này đã push;
- `SHA256SUMS`, `LICENSE` và `NOTICE`;
- image trên GHCR, gắn tag `<version>`, `<major>.<minor>`, `<major>` và `latest`;
- một provenance attestation cho image, JAR và bộ quickstart;
- một GitHub release với nội dung là mục `CHANGELOG.md` của phiên bản, theo sau là digest của
  image, các lệnh quickstart, và cách kiểm tra các tệp tải về.

Một tag `v<version>-rc.<n>` trên `release/<version>` hoặc `hotfix/<version>` publish một release
candidate theo cùng cách, được đánh dấu là pre-release, với image chỉ gắn tag
`<version>-rc.<n>` để không có gì đang theo `latest` bị chuyển sang nó. Workflow cũng có thể được
chạy bằng tay cho một tag đã có sẵn.

Để phát hành một phiên bản, xem [Releasing](../CONTRIBUTING.md#releasing): hai lệnh,
`scripts/release.sh start <version>` và, sau khi pull request của nó được merge,
`scripts/release.sh finish <version>`.

Kiểm tra những gì bạn đã tải về:

```bash
sha256sum --check SHA256SUMS
gh attestation verify releaseflow-<version>.jar \
    --repo hoangluongtran0309/ReleaseFlow
```

Ghim một hệ thống triển khai theo digest thay vì theo một tag có thể thay đổi:

```bash
docker pull ghcr.io/hoangluongtran0309/releaseflow@sha256:<digest>
```
