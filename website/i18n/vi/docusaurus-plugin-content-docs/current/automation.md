# Automation

Quy tắc gửi một release note đã publish tới nơi người đọc của nó vẫn thường xem, và changelog
công khai publish nó để bất kỳ ai cũng đọc được.

## Quy tắc {#rules}

Một quy tắc gửi release note đã publish tới nơi người đọc của nó vẫn thường xem. Mở
**Automation** trong thanh bên, mục chỉ quản trị viên mới thấy. Một quy tắc nêu rõ điều gì khiến
nó chạy, project nó theo dõi (hoặc mọi project), và các action nó thực hiện theo thứ tự. Mỗi
action nêu audience và ngôn ngữ của release note mà nó gửi.

![Các rule automation cùng trigger và trạng thái bật hay tắt của từng rule; một webhook path đã được che](assets/automation/a-1-rules.webp)

Có năm điều có thể khiến một quy tắc chạy:

| Chạy khi | Cần gì | Điều gì xảy ra |
| --- | --- | --- |
| Release được publish | Không cần gì | Mỗi quy tắc khớp chạy một lần cho mỗi release |
| Chạy bằng tay | Một release đã publish và một request ID | Cùng request ID là cùng một lần chạy, không bao giờ gửi lần thứ hai |
| Theo lịch | Một release đã publish, một biểu thức cron sáu trường và một múi giờ IANA | Release được gửi lại theo lịch đó. Những lần chạy bị lỡ trong lúc ReleaseFlow ngừng hoạt động gộp thành một lần chạy bù |
| Trước release dự kiến | Thời gian báo trước từ 0 đến 365 ngày | Một release đã duyệt có thời điểm dự kiến được thông báo trước chừng ấy thời gian. Dời lịch release sẽ có thêm một lần nhắc |
| Do hệ thống khác gọi | Không cần gì; ReleaseFlow tạo đường dẫn và secret | Một lời gọi có chữ ký nêu một release đã publish và bắt đầu một lần chạy |

Quy tắc theo lịch và quy tắc nhắc trước chỉ nhận những action chỉ để thông báo cho mọi người —
Slack, email và Microsoft Teams: không có ai theo dõi khi chúng chạy. Quy tắc theo lịch lấy
project từ release mà nó lặp lại. **Xem lần chạy tới** trên trang, hoặc
`POST /api/automation/rules/cron-preview`, cho biết khi nào một biểu thức sẽ chạy lần tới,
trước khi quy tắc nào lưu nó.

![Thử một lịch cron ở một múi giờ: trang cho biết lần chạy tới](assets/automation/a-3-schedule.webp)

Viết quy tắc trước; quy tắc mới luôn ở trạng thái tắt. Bật nó là lúc ReleaseFlow kiểm tra rằng
các lần gửi có thể thực hiện được: project và mọi audience thuộc Organization của bạn, ngôn ngữ
là một ngôn ngữ Organization của bạn viết release note, project của action GitHub Release có
đúng một nguồn GitHub đang kết nối, hệ thống triển khai có khả năng thực hiện action đó, và cấu hình cùng
secret đều dùng được. Một quy tắc bị từ chối sẽ cho biết điều nào trong số đó không đạt.

![Bảng quy tắc với một quy tắc được đánh dấu là gửi tới một audience đã ngừng dùng; đường dẫn gọi của một quy tắc khác được che](assets/automation/a-12-rule-marked.webp)

## Action {#actions}

Có tám loại action:

| Action | Cần gì | Làm gì |
| --- | --- | --- |
| GitHub Release | Nguồn GitHub đang kết nối của chính project và access token của nó | Publish release note làm nội dung release của tag phiên bản, có đánh dấu trong body để lần lặp lại nhận ra phần việc của chính nó |
| Slack | Một incoming webhook URL, cũng là secret của action | Đăng release note vào channel bằng định dạng mrkdwn của Slack, tối đa 39.000 ký tự |
| Email | `RELEASEFLOW_AUTOMATION_EMAIL_FROM` và một SMTP server | Gửi release note tới từ 1 đến 100 địa chỉ |
| Changelog công khai | Không cần gì | Publish release note trên trang changelog và RSS feed của chính bạn |
| Notion | ID của trang cha và một integration token | Tạo release note thành một trang con có tiêu đề `Release <version>`, tối đa 450.000 byte |
| Confluence | Một site Cloud, email của tài khoản, ID số của space, trang cha không bắt buộc, và một API token | Tạo một trang có tiêu đề `Release <version>` trong space đó, tối đa 2.000.000 byte |
| Microsoft Teams | URL callback của Workflows, cũng là secret của action | Đăng release note dưới dạng văn bản thường vào chat hoặc channel mà flow nhắm tới, request tối đa 28 KiB |
| Zendesk | Một subdomain, client ID và secret OAuth, ID số của section, và user segment không bắt buộc | Publish release note thành một bài viết Help Center bằng ngôn ngữ của action, tối đa 1.000.000 byte |

![Một quy tắc chạy khi release được publish, với chín action theo thứ tự; site Atlassian và trang Notion được che](assets/automation/a-2-rule-editor.webp)

Một Slack webhook URL phải trỏ tới một origin mà hệ thống triển khai cho phép — `hooks.slack.com`
hoặc `hooks.slack-gov.com`, trừ khi `RELEASEFLOW_SLACK_ALLOWED_HOSTS` quy định khác — và được
kiểm tra lại trước mỗi lần gửi. Một site Confluence được kiểm tra theo cách tương tự, nhưng dựa
trên hình dạng thay vì danh sách: nó phải đúng một nhãn ngay dưới `atlassian.net`, qua HTTPS,
không có gì sau host. ID trang Notion là 32 ký tự thập lục phân mà Notion hiển thị, có hoặc
không có dấu gạch nối. Callback Microsoft Teams phải là URL Workflows dạng HTTPS mà flow hiển thị
— một nhãn ngay dưới `environment.api.powerplatform.com`, đường dẫn trigger của Workflows, và
chữ ký `sig` của chính nó — còn subdomain Zendesk là một nhãn, không phải URL, nên help centre
duy nhất một action truy cập được là của chính nó. Trang Confluence mang một comment HTML ghi tên
lần chạy đã tạo ra nó; không có gì đọc lại comment đó, nên một lần gửi mà Notion hoặc Confluence
không bao giờ xác nhận sẽ giữ trạng thái không rõ kết quả cho tới khi một người chấp nhận có thêm
trang thứ hai; xem thêm [trang Notion hiển thị những gì](#what-a-notion-page-shows). Secret chỉ ghi được: một khi đã lưu, không phản hồi, trang hay log nào lặp lại nó,
và để trống trường này khi sửa sẽ giữ nguyên secret đang có.

![GitHub Release do một rule viết từ note contributor](assets/automation/a-4-github-release.webp)

![Email một rule đã gửi kèm note đã publish](assets/automation/a-4-email.webp)

![Tin nhắn Slack một rule đã đăng cho release](assets/automation/a-5-slack.webp)

![Trang Notion một rule đã tạo cho release](assets/automation/a-5-notion.webp)

![Trang Confluence một rule đã tạo cho release](assets/automation/a-5-confluence.webp)

### Trang Notion hiển thị những gì {#what-a-notion-page-shows}

Trang Notion chứa nội dung của note, với vài điểm khác:

- **Tên release chỉ nằm ở tiêu đề trang.** Dòng tiêu đề ReleaseFlow viết ở đầu note, như "Bản
  phát hành 1.4.0", được bỏ đi. Khi tạo trang, Notion cũng bỏ mọi tiêu đề `#` khác ở dòng đầu của
  note. Muốn có tiêu đề riêng ở đó, hãy viết nó bằng `##`.
- **`<` và `$` hiển thị đúng như đã viết.** Notion sẽ hiểu `<file>` là thẻ của riêng nó và `$…$` là
  công thức toán, nên ReleaseFlow escape cả hai khi chúng nằm ngoài code. Thẻ Notion mà bạn cố ý
  đặt trong template cũng hiện ra dưới dạng chữ.
- **Ảnh nằm trong một dòng chữ trở thành liên kết** mang alt text của ảnh. Ảnh đứng riêng, có dòng
  trống trước và sau, vẫn là ảnh.
- **Notion tự thêm liên kết, và ReleaseFlow gỡ chúng.** Notion biến những tên như `README.md`,
  `cli.properties` hoặc `localhost` thành liên kết tới trang web có tên đó, vốn có thể thuộc về bất kỳ
  ai. ReleaseFlow gỡ chúng ngay sau khi ghi trang; xem
  [liên kết do Notion tự thêm](#the-links-notion-adds). Địa chỉ viết đầy đủ, như
  `http://localhost:8090`, vẫn giữ liên kết.

### Liên kết do Notion tự thêm {#the-links-notion-adds}

Sau khi một lần gửi hoặc một bản sửa tới Notion thành công, ReleaseFlow đọc trang và gỡ những liên kết
do Notion tự thêm mà note không có. Việc này chạy khi không còn lần gửi nào khác đang chờ, và chỉ khi
note có một tên mà Notion có thể biến thành liên kết. Dù kết quả ra sao, lần gửi vẫn là **Thành công**,
và lần chạy cho biết việc gỡ đi đến đâu:

| Lần chạy cho biết | `linkCleanup.status` | Ý nghĩa |
| --- | --- | --- |
| Đang chờ được gỡ | `PENDING`, `RUNNING` | Trang đã được ghi; tiếp theo là các liên kết |
| Đã gỡ 3 liên kết, hoặc không có dòng nào | `CLEAN` | Không còn liên kết nào do Notion tự thêm. Nếu Notion không thêm gì thì không hiện dòng nào |
| Trang vẫn còn 2 liên kết, hoặc có thể vẫn còn | `LINKS_REMAIN` | Xem lý do bên dưới |
| Một bản sửa sau đó đã ghi lại trang này | `SUPERSEDED` | Dòng của chính bản sửa đó cho biết các liên kết ra sao |

| `linkCleanup.reason` | Vì sao liên kết còn lại |
| --- | --- |
| `notion_links_read_denied` | Notion từ chối cho đọc trang: hãy kiểm tra token và quyền **Read content** của integration |
| `notion_links_update_denied` | Notion từ chối cho sửa trang: hãy kiểm tra quyền **Update content** của integration |
| `notion_links_page_changed` | Người sửa trang gần nhất không phải integration, hoặc trang không còn, nằm trong thùng rác, đã lưu trữ hay không còn được chia sẻ. ReleaseFlow để nguyên cả trang |
| `notion_links_other_block` | Liên kết nằm trong loại khối mà ReleaseFlow không sửa, như chú thích ảnh, hoặc trong đoạn chữ không phải của note |
| `notion_links_limit_reached` | Trang cần hơn 40 lời gọi hoặc hơn một phút |
| `notion_links_unanswered` | Notion không trả lời, hoặc yêu cầu ReleaseFlow chờ quá lâu |
| `notion_links_refused` | Notion từ chối một thay đổi, hoặc vẫn giữ liên kết |
| `notion_links_step_stopped` | ReleaseFlow dừng trước khi làm xong |
| `notion_links_page_unknown` | Lần gửi không ghi lại liên kết tới trang nào |

ReleaseFlow sửa được đoạn văn, tiêu đề, mục danh sách, mục việc cần làm, trích dẫn và hàng của bảng.

ReleaseFlow không tự thử lại, nhưng lần sửa tiếp theo của trang sẽ gỡ các liên kết một lần nữa. Bạn cũng
có thể tự gỡ chúng trong Notion. Khi đó bạn thành người sửa trang gần nhất, và ReleaseFlow từ chối gửi
bản sửa cho trang đó (`notion_page_edited`). Muốn Notion không biến một tên thành liên kết ngay từ đầu,
hãy viết tên đó dưới dạng code trong note, giữa hai dấu backtick. Lý do của bản sửa hiện đúng như đã gõ,
kể cả dấu backtick, nên cách này không dùng được ở đó.

Các trang được gửi trước 1.6.0 giữ những liên kết đang có cho tới khi được sửa.

## Quy tắc do hệ thống khác gọi {#a-rule-another-system-calls}

Lưu một quy tắc chạy khi có hệ thống khác gọi sẽ tạo cho nó một đường dẫn và một secret 256 bit,
cả hai chỉ hiện một lần. **Xoay secret** thay secret và giữ nguyên đường dẫn; secret cũ ngừng
hoạt động ngay lập tức.

![Secret của một rule do hệ thống khác gọi, chỉ hiện một lần sau khi đổi secret; đã được che](assets/automation/a-6-webhook-secret.webp)

Một lời gọi là một `POST` tới đường dẫn đó với `{"releaseId": "…"}` và ba header:

| Header | Chứa gì |
| --- | --- |
| `X-ReleaseFlow-Timestamp` | Số giây tính từ epoch, lệch không quá năm phút so với hiện tại |
| `X-ReleaseFlow-Delivery` | Một UUID, gửi lại y nguyên khi thử lại để không có gì bị gửi hai lần |
| `X-ReleaseFlow-Signature-256` | `sha256=` và HMAC-SHA256 dạng hex như dưới đây |

Chữ ký bao gồm timestamp, delivery, phương thức viết hoa, đường dẫn request, và SHA-256 dạng hex
của body, mỗi thứ một dòng:

```bash
BODY='{"releaseId":"<release>"}'
TS=$(date +%s)
DELIVERY=$(uuidgen)
PATH_='/webhooks/automation/<webhook>'
DIGEST=$(printf '%s' "$BODY" | openssl dgst -sha256 -hex | cut -d' ' -f2)
SIGNATURE=$(printf '%s\n%s\nPOST\n%s\n%s' "$TS" "$DELIVERY" "$PATH_" "$DIGEST" \
  | openssl dgst -sha256 -hmac "$SECRET" -hex | cut -d' ' -f2)
curl -X POST "http://localhost:8080$PATH_" \
  -H "X-ReleaseFlow-Timestamp: $TS" \
  -H "X-ReleaseFlow-Delivery: $DELIVERY" \
  -H "X-ReleaseFlow-Signature-256: sha256=$SIGNATURE" \
  -H 'Content-Type: application/json' -d "$BODY"
```

Phản hồi là `202` với `{"runId", "status", "statusPath"}`. Một lời gọi `GET` có chữ ký tới
`statusPath` đó cho biết lần chạy kết thúc ra sao. Organization là của quy tắc, không bao giờ
lấy từ body. Body lớn hơn 64 KiB trả về `413`; đường dẫn không tồn tại, quy tắc đang tắt, thời
điểm lệch quá năm phút, và chữ ký sai đều trả về `401`.

[Trang Release đã duyệt](release-notes.md#before-publishing) liệt kê các Action của quy tắc
Publish đang bật sẽ bị bỏ qua hoặc thất bại khi kiểm tra Release note, kèm lý do theo từng
Audience và ngôn ngữ, và các Action sau một lần thất bại trong cùng quy tắc, mà lượt chạy không
bao giờ tới. Một quy tắc vẫn bật sau khi Audience của nó ngừng dùng. Quy tắc cũng có
thể chọn Audience hoặc ngôn ngữ được thêm sau khi duyệt, khi Release chưa có Release note
tương ứng. Publish kiểm tra các Release note đã được tạo lúc duyệt. Danh sách chỉ xét quy tắc
Publish. Quy tắc thủ công, theo lịch, nhắc trước giờ phát hành hoặc qua yêu cầu có chữ ký
được xét khi Action chạy.

## Lần chạy {#runs}

Publish một release chỉ ghi nhận rằng việc đó đã xảy ra, không làm gì thêm, nên một quy tắc
không ai thực hiện được không bao giờ cản trở một release. Trong vòng một giây, worker tạo một
lần chạy cho mỗi quy tắc khớp và đi qua lần lượt các action của nó. Lịch sử chạy cho thấy từng
lần gửi và kết quả của nó. Action đầu tiên thất bại sẽ chặn các action phía sau, và **Chạy lại**
chỉ lặp lại đúng action đó. Một action mà không ai xác nhận được kết quả — kết nối bị ngắt sau
khi request đã đi, hoặc worker dừng trong năm phút — được ghi là không rõ kết quả và không bao
giờ tự gửi lại; lặp lại nó sẽ yêu cầu bạn xác nhận rằng lần gửi có thể xảy ra hai lần. Một
action mà request chắc chắn chưa hề đi — nơi nhận từ chối kết nối, host của nó không phân giải
được, kết nối hết thời gian khi đang mở, hoặc bắt tay TLS thất bại; với email, không kết nối được
tới mail server — thì thất bại với `destination_unreachable`: không gì có thể đã tới nơi, nên
**Chạy lại** gửi nó mà không hỏi. Một help centre Zendesk không kết nối được cũng thất bại như vậy
ngay ở request lấy token; mọi lỗi khác của request đó là `zendesk_auth_rejected` hoặc
`zendesk_auth_unavailable`. Mỗi lần gọi phải kết nối trong một nửa
`RELEASEFLOW_AUTOMATION_TIMEOUT` và có câu trả lời trong toàn bộ thời gian đó, kể cả email.
**Huỷ** để action đang thực hiện ghi lại kết quả của nó và dừng các action còn lại. Nút này chỉ
hiện khi còn một action đang chờ hoặc đang thực hiện; với một lần chạy không còn gì, lệnh huỷ qua
API, hoặc từ một trang đã mở từ trước, trả về lần chạy đúng như cũ và không thay đổi gì.

Một action cho một audience đã [ngừng dùng](release-notes.md#retiring-an-audience) được **bỏ
qua** với `audience_retired` trước khi gọi bất cứ thứ gì: không có gì được gửi cho nó, các action
phía sau vẫn chạy, và một lần chạy mà các action khác thành công thì thành công. Lịch sử chạy
đánh dấu action đó **Đã bỏ qua** và nói lý do, và trang Automation đánh dấu một quy tắc vẫn gửi
tới audience đã ngừng dùng. Bật một quy tắc như vậy bị từ chối với
`409 automation_audience_retired`; trước hết hãy trỏ action sang một audience đang dùng, hoặc
dùng lại audience đó. Trạng thái của một action qua API là `PENDING`, `RUNNING`, `SUCCEEDED`,
`FAILED`, `UNKNOWN`, `CANCELLED` hoặc `SKIPPED`.

Một action mà note của nó không có gì cho audience của nó cũng được **bỏ qua**, với
`nothing_for_audience`: không thay đổi nào trong release liên quan tới audience đó, nên note của
nó chỉ có tiêu đề, tóm tắt release, và dòng nói rằng release này không có gì liên quan tới họ.
Không có gì được gửi, nên không có mục changelog công khai, trang, bài viết hay tin nhắn nào chỉ
nói điều đó, và phần còn lại của lần chạy tiếp tục như với một audience đã ngừng dùng. Việc này
được quyết định khi action chạy, với mọi trigger, từ các thay đổi của release theo đúng quy tắc
chọn thay đổi cho một note (xem
[Release Note](release-notes.md#what-each-audience-reads)), không bao giờ từ nội dung của note.
Các bước kiểm tra theo thứ tự này: audience đã ngừng dùng được bỏ qua với `audience_retired`; action
không có note sẵn sàng thất bại với `release_note_missing`; note do một người sửa, hoặc note có bản
sửa đổi mới nhất do một người viết tay, được gửi đúng như đã viết, dù các thay đổi của nó nói gì; và
chỉ sau đó note không có gì cho audience của nó mới bị bỏ qua. Muốn gửi một note như vậy có chủ ý, hãy sửa nó trước khi publish. Bật một quy tắc không
bao giờ bị từ chối vì lý do này, vì một quy tắc tồn tại lâu hơn mọi release.

Các thay đổi được đọc theo trạng thái lúc action chạy, nên một note đã publish và việc bỏ qua nó
có thể không khớp nhau. Nếu sau khi publish, một lần review bỏ cờ phá vỡ tương thích của một thay
đổi, hoặc AI được nhờ viết một narrative còn thiếu, thì một thay đổi mà note liệt kê có thể không
còn liên quan tới audience, và chạy lại quy tắc sẽ bỏ qua một note vốn có nội dung. Ngược lại, một
note nói rằng không có gì liên quan tới audience của nó sẽ được gửi khi một thay đổi của nó trở nên
liên quan. Dựng lại note
([Sửa một release note đã publish](release-notes.md#correcting-a-published-note)) đưa nội dung của
nó về khớp với các thay đổi, nên việc bỏ qua và note lại khớp nhau. Xem
[amendment của ADR-0035](adr/0035-evidence-bound-notes-and-audience-relevance.md#amendment-2026-11-19-an-action-whose-note-has-nothing-for-its-audience).

![Lần chạy của một quy tắc cho một release, Thành công: mười lần gửi theo thứ tự, lần thứ sáu là Email Đã bỏ qua với audience_retired và câu giải thích không gửi gì và các action sau vẫn chạy](assets/automation/a-11-skipped-action.webp)

![Lần chạy của một quy tắc cho một release, Thành công: chín lần gửi theo thứ tự; Slack, Email, Confluence và Microsoft Teams Đã bỏ qua với nothing_for_audience và câu rằng release không có thay đổi nào liên quan tới audience của chúng, nên không gửi gì và các Action sau vẫn chạy; GitHub Release, changelog công khai, Notion và Zendesk Thành công](assets/automation/a-13-skipped-nothing-for-audience.webp)

![Một lần chạy có action GitHub Release thất bại với github_release_conflict: các action sau nó đang chờ, cùng nút chạy lại và huỷ](assets/automation/a-7-run-failed.webp)

Action GitHub Release mượn nguồn GitHub của project, nên nó phụ thuộc vào việc nguồn đó còn kết
nối. Một lần chạy ghi lại repository của nguồn GitHub đang kết nối duy nhất của project, hoặc,
khi không có nguồn nào đang kết nối, của nguồn duy nhất đã
[ngắt kết nối](sources.md#disconnect-a-source). Khi nguồn của repository đã ghi bị ngắt kết nối,
action thất bại với `github_source_disconnected` trước khi gọi bất cứ thứ gì, và **chạy lại** sẽ
thành công khi cùng repository đó được kết nối lại. Không có một repository duy nhất để ghi thì
nó thất bại với `github_source_missing`. Ngắt kết nối không bao giờ tắt một quy tắc: trang xác
nhận liệt kê các quy tắc đang bật mà nó để lại không có token, và trang Automation đánh dấu từng
quy tắc **Chưa kết nối nguồn GitHub** cho tới khi project có lại một nguồn.

![Một lần chạy không rõ kết quả: action Zendesk ghi Không rõ kết quả, cảnh báo việc này có thể gửi hai lần, và Chạy lại là nút duy nhất](assets/automation/a-8-run-unknown.webp)

## Gửi một bản sửa {#delivering-a-correction}

Một [note đã sửa](release-notes.md#correcting-a-published-note) không tới đâu cả cho tới khi
một người gửi nó: lưu một bản sửa đổi không gửi gì, và việc publish, một lịch, một lời nhắc hay
một lời gọi có chữ ký không bao giờ bắt đầu một bản sửa
([ADR-0046](adr/0046-correcting-a-published-note.md#amendment-2026-11-21-the-correction-run)).
Quản trị viên mở **Gửi bản sửa** trên một quy tắc, hoặc **Gửi bản sửa** bên cạnh một nơi nhận mà
trang release đánh dấu **Chưa cập nhật**, rồi chọn một release đã publish. Trang release chỉ hiện
liên kết đó ở nơi mà biểu mẫu đề xuất; ở nơi khác nó nêu lý do của biểu mẫu, và bên cạnh một lần
gửi tới Zendesk nó ghi **Sửa trực tiếp trong Zendesk**, liên kết tới bài viết, kèm tệp tải về của bản sửa
đổi mới nhất. Biểu mẫu liệt kê mọi action của quy tắc:

- **Được đề xuất như một bản sửa:** nó đã gửi release này, và note có một bản sửa đổi mới hơn bản
  mà lần gửi đó mang theo. Dòng của nó cho biết bản sửa đổi nào sẽ được gửi và nơi nhận đang giữ
  bản nào. Các action changelog công khai, GitHub Release, Confluence và Notion được chọn sẵn, vì ở
  đó bản sửa thay thế nội dung mọi người đọc; các action Slack, Microsoft Teams và email được đề xuất nhưng không
  chọn sẵn, vì mỗi bản sửa ở đó là thêm một tin nhắn.
- **Được đề xuất như lần gửi đầu tiên:** mọi lần chạy của nó cho release này đều bị bỏ qua, nên nó
  chưa từng nhận note
  ([ADR-0046, sửa đổi ngày 2026-12-13](adr/0046-correcting-a-published-note.md#amendment-2026-12-13-slice-b-and-a-first-delivery-from-the-correction-form)).
  Nó nhận bản sửa đổi mới nhất đúng như lúc publish sẽ gửi, không có lý do và không có tiêu đề
  "Đã sửa", và không bao giờ được chọn sẵn.
- **Không được đề xuất**, với lý do đầu tiên đúng, theo thứ tự này: audience của nó đã ngừng
  dùng; Zendesk giữ bài viết đã publish, nên hãy sửa tay ở đó; không ai biết lần gửi gần nhất của
  nó đã đến hay chưa, nên hãy xử lý lần chạy đó trước; một lần gửi của nó chưa xong; nó chỉ từng bị
  bỏ qua và không có gì trong release liên quan tới audience của nó, nên nó sẽ lại bị bỏ qua; nó
  chưa từng gửi release này; lần gửi gần nhất của nó không ghi lại liên kết tới trang nào, nên
  không biết phải sửa trang nào; lần gửi gần nhất của nó ghi một trang trên site Confluence khác
  với site của action, nên hãy sửa trực tiếp trang đó ở site kia; hoặc nó đã giữ bản sửa đổi mới
  nhất. Một action chưa từng chạy
  cho release này, chẳng hạn một action được thêm vào quy tắc về sau, được gửi qua một quy tắc
  chạy bằng tay có action đó. Action có lần chạy thất bại có thể được chạy lại, việc này gửi bản
  sửa đổi mà lần chạy đó mang theo; sau đó sẽ có đề xuất sửa.

Xử lý một lần gửi không rõ kết quả tới Slack, Teams hoặc email bằng cách chạy lại sẽ gửi bản sửa
đổi mà lần chạy đó mang theo, lần thứ hai nếu lần đầu đã đến; bản sửa đổi mới hơn sẽ đi sau trong
một bản sửa riêng.

**Lý do** là điều mọi bản sửa được chọn hiển thị dưới dòng "Đã sửa vào"; lần gửi đầu tiên thì không
hiển thị. Ban đầu nó là lý do của các bản sửa đổi mà các bản sửa được chọn chưa nhận; hãy sửa nó
để nói người đọc sẽ thấy gì thay đổi. Tối đa 500 ký tự, bằng ngôn ngữ của note, và các bản sửa của
một lần chạy dùng một ngôn ngữ: hãy gửi mỗi ngôn ngữ bằng một bản sửa riêng. Một lần gửi đầu tiên
bằng ngôn ngữ khác có thể đi chung lần chạy.

![Biểu mẫu Gửi bản sửa của R1 cho v1.6.0: GitHub Release, Notion và Confluence được chọn sẵn, Slack, email và Microsoft Teams cũng được đánh dấu, changelog công khai và Zendesk không được đề xuất, và lý do đã viết](assets/automation/a-14-deliver-a-correction.webp)

Mỗi nơi nhận nhận được gì:

| Nơi nhận | Một bản sửa |
| --- | --- |
| Changelog công khai | Một bản sửa đổi được thêm vào mục; xem [Một mục đã sửa](#a-corrected-entry). |
| Confluence | Một phiên bản mới của trang mà lần gửi đã ghi lại: dòng "Corrected on 13 December 2026: {lý do}" và note, với lý do cùng `releaseflow-action:{lần chạy}` làm thông điệp phiên bản, để lịch sử trang cho biết ai đã đổi nó và vì sao. Tiêu đề giữ nguyên. |
| Notion | Nội dung của trang mà lần gửi đã tạo, được thay tại chỗ: dòng "Corrected on 13 December 2026: {lý do}" và note. Tiêu đề và vị trí của trang giữ nguyên, và lịch sử trang của Notion giữ nội dung cũ. |
| GitHub Release | Release của tag phiên bản, được sửa tại chỗ: phần nội dung của nó trở thành dòng "Corrected on 13 December 2026: {lý do}", note, và dấu đánh dấu của lần gửi đã tạo release, để mọi bản sửa sau tìm đúng release đó. Tag, tên và tệp đính kèm của nó giữ nguyên. |
| Slack, Microsoft Teams, email | Một tin nhắn mới: "Corrected: Release 1.4.0", dòng "Corrected on 13 December 2026: {lý do}", rồi tới note. Tiêu đề và dòng đó theo ngôn ngữ của note (tiếng Việt: "Đã sửa: Bản phát hành 1.4.0" và "Đã sửa vào ngày 13 tháng 12 năm 2026: {lý do}"), và ngày là ngày lần chạy được tạo, theo UTC. Tin nhắn không sửa hay thu hồi được, nên tin trước vẫn còn. |

![Hiệu chỉnh của ReleaseFlow trên Slack: một tin mới "Corrected: Release v1.6.0" kèm lý do, rồi note cho operator với bước nâng cấp đã bổ sung](assets/automation/a-20-correction-messages.webp)

Trong lịch sử chạy, lần chạy là một **Bản sửa**, kèm lý do và người yêu cầu, và mỗi action ghi
"Bản sửa: bản sửa đổi 3, thay cho bản sửa đổi 1" hoặc "Lần gửi đầu tiên của bản sửa đổi 3". Nó chỉ
gồm các action được chọn, theo thứ tự của quy tắc, và ngoài ra chạy như mọi lần chạy khác: action
đầu tiên không thành công sẽ chặn các action sau nó, một kết quả không rõ chỉ được lặp lại khi một
người xác nhận, và action có audience đã ngừng dùng trong lúc đó bị bỏ qua với `audience_retired`.
Một bản sửa không bao giờ bị bỏ qua với `nothing_for_audience`: nó thay thế thứ mà nơi nhận đang
giữ, và bỏ qua nó sẽ để lại một nội dung mà note không còn nói. Lần gửi đầu tiên thì có thể bị bỏ
qua, như mọi lần gửi.

![Lượt chạy "Bản sửa" của R1 Announce trên v1.6.0: dbvault Lead khởi chạy kèm lý do, thành công, sáu lần gửi đều ghi "Bản sửa: bản sửa đổi 2, thay cho bản sửa đổi 1"](assets/automation/a-15-correction-run.webp)

### Sửa một GitHub Release {#correcting-a-github-release}

Một bản sửa GitHub Release đọc release của tag phiên bản trước, và chỉ ghi đè lên phần nội dung mà
lần gửi được sửa đã gửi
([ADR-0046, sửa đổi ngày 2026-12-13](adr/0046-correcting-a-published-note.md#1-what-each-destination-receives)).
ReleaseFlow ghi lại SHA-256 của mọi phần nội dung mà một action GitHub Release gửi, để nhận ra nội
dung đó về sau; GitHub giữ nguyên nội dung từng byte, và chỉ ký tự xuống dòng được đọc như `\n`.
Không gì được ghi, và action thất bại, khi:

- tag không có release, hoặc release đã thành bản nháp: `github_release_missing`;
- nội dung thiếu dấu đánh dấu của lần gửi đã tạo release, nên nó là của người khác:
  `github_release_conflict`;
- nội dung không phải thứ lần gửi được sửa đã gửi, vì một người đã sửa nó trên GitHub:
  `github_release_edited`. Hãy sửa release đó bằng tay trên GitHub; ReleaseFlow không bao giờ ghi
  đè lên chỗ một người đã sửa;
- đọc release thất bại: `github_unavailable`, hoặc `github_rejected` khi GitHub từ chối token; hoặc
  GitHub từ chối chính việc sửa (`github_rejected`; `404` là `github_release_missing`).

Một bản sửa thất bại có thể được chạy lại, và lần chạy lại bắt đầu từ bước đọc. Một lần sửa không
ai biết kết quả, do `5xx` hoặc kết nối mất sau khi đã gửi, là không rõ, như mọi lần gửi; chạy lại
nó kèm xác nhận gửi trùng sẽ đọc release trước, và nếu nội dung đã là thứ nó gửi thì lần sửa đã tới
nơi, nên nó thành công mà không sửa lần hai. Sửa một release cần cùng quyền token như tạo release,
nên token publish được release thì cũng sửa được. Một lần gửi từ trước khi ReleaseFlow ghi lại các
mã hash này là lần gửi đầu tiên của release, và nội dung của nó được dựng lại từ note nó mang theo
cùng dấu đánh dấu của nó.

![GitHub Release v1.6.0 được sửa tại chỗ: dòng "Corrected on 24 December 2026" kèm lý do, rồi bản 2 của note với bước nâng cấp đã bổ sung; tag và tệp đính kèm giữ nguyên](assets/automation/a-17-correction-github.webp)

### Sửa một trang Confluence {#correcting-a-confluence-page}

Một bản sửa Confluence đọc trang mà lần gửi được sửa đã ghi lại, bằng
`GET /wiki/api/v2/pages/{id}?body-format=storage`, và chỉ ghi phiên bản tiếp theo lên phiên bản
mà ReleaseFlow ghi gần nhất: phiên bản 1 của trang do lần gửi đầu tiên tạo, hoặc một phiên bản có
thông điệp nêu tên lần gửi được sửa
([ADR-0046, sửa đổi ngày 2026-12-13](adr/0046-correcting-a-published-note.md#1-what-each-destination-receives)).
Nó nêu số phiên bản tiếp theo, nên Confluence từ chối bằng `409` nếu có ai lưu một phiên bản ở
giữa. Không gì được ghi, và action thất bại, khi:

- trang không còn, hoặc không ở trạng thái hiện hành (trong thùng rác, hoặc đã lưu trữ), có người
  đã lưu một phiên bản không do ReleaseFlow ghi, hoặc Confluence trả về `409`:
  `confluence_page_edited`. Hãy sửa trang bằng tay trong Confluence; ReleaseFlow không bao giờ ghi
  đè lên phiên bản của một người;
- đọc trang thất bại: `correction_read_failed`, hoặc `confluence_rejected` khi Confluence từ chối
  token; hoặc Confluence từ chối phiên bản mới (`confluence_rejected`);
- lần gửi được sửa không ghi lại liên kết tới trang nào: `correction_target_unknown`; hoặc ghi một
  trang trên site khác với site của action: `correction_target_other_site`. Cả hai đều thất bại
  trước mọi lời gọi. Lần gửi như vậy vốn không được đề xuất (`TARGET_UNKNOWN` hoặc `OTHER_SITE`):
  phần đề xuất đọc liên kết đã ghi đúng như lần chạy đọc nó. Một lần chạy lấy cấu hình của action
  lúc nó được tạo, nên sửa site sau đó không đổi nơi lần chạy đó ghi; lần chạy vẫn đọc lại liên kết
  trước khi gọi bất cứ gì. Site được so sánh như một origin, nên viết lại nó bằng chữ hoa khác hay
  thêm dấu gạch chéo cuối vẫn là cùng một site.

Một bản sửa thất bại có thể được chạy lại, và lần chạy lại đọc trang lần nữa. Một phiên bản không
ai biết kết quả là không rõ; chạy lại nó kèm xác nhận gửi trùng sẽ đọc trước, và nếu phiên bản
hiện hành có thông điệp nêu tên lần chạy này thì lần ghi đã tới nơi, nên không gì được ghi hai lần.

Một API token có phạm vi cần thêm `read:page:confluence` để sửa trang, trong khi tạo trang chỉ cần
`write:page:confluence`. Với token kiểu cũ, tài khoản vẫn phải được phép xem và sửa trang, điều mà
một hạn chế trên trang có thể từ chối. Bật quy tắc không kiểm tra điều nào trong số này: thiếu quyền
làm bản sửa thất bại với `confluence_rejected`, và không gì được ghi.

![Trang Confluence của DBA sau hiệu chỉnh: dòng "Corrected on 24 December 2026" kèm lý do, rồi note với câu bổ sung về cli.properties và DBVAULT_URL](assets/automation/a-18-correction-confluence.webp)

### Sửa một trang Notion {#correcting-a-notion-page}

Một bản sửa Notion đọc trang mà lần gửi được sửa đã tạo, bằng `GET /v1/pages/{id}`, và thay nội
dung của nó bằng `PATCH /v1/pages/{id}/markdown` (`replace_content`) chỉ khi integration vẫn là
người sửa trang gần nhất
([ADR-0046, sửa đổi ngày 2026-12-13](adr/0046-correcting-a-published-note.md#1-what-each-destination-receives)).
ID của trang là 32 chữ số thập lục phân ở cuối liên kết mà lần gửi đã ghi lại, chính là liên kết
Notion trả về: `https://www.notion.so/…` với trang tạo trước khi Notion chuyển liên kết của mình
trong năm 2026, `https://app.notion.com/p/…` từ đó về sau; cả hai đều được nhận ra. Lý do được
escape để markdown của Notion hiển thị đúng như đã viết, và các dấu xuống dòng của nó trở thành
dấu cách. Note được viết như trong một lần gửi; xem
[trang Notion hiển thị những gì](#what-a-notion-page-shows). Bản sửa được viết cho Notion-Version
`2026-03-11`, phiên bản ReleaseFlow cố định. Nếu Notion đã lưu nhưng cảnh báo rằng nó đã đổi hoặc bỏ
qua điều gì, log ghi mã của các cảnh báo đó và action vẫn thành công. Không gì được ghi, và action
thất bại, khi:

- trang không còn hoặc không còn được chia sẻ với integration (Notion trả về `404` cho cả hai),
  nằm trong thùng rác, hoặc đã lưu trữ, hoặc người sửa nó gần nhất không phải integration:
  `notion_page_edited`. Hãy sửa trang bằng tay trong Notion; ReleaseFlow không bao giờ ghi đè lên
  chỗ sửa của một người có trước lần đọc;
- đọc trang thất bại: `correction_read_failed`, hoặc `notion_rejected` khi Notion từ chối token;
  hoặc Notion từ chối việc thay nội dung (`notion_rejected`);
- nội dung vượt giới hạn yêu cầu 500 KB của Notion, hoặc sẽ tạo hơn 5.000 block:
  `notion_content_too_large`, trước mọi lời gọi;
- lần gửi được sửa không ghi lại liên kết tới trang nào: `correction_target_unknown`, trước mọi
  lời gọi. Lần gửi như vậy vốn không được đề xuất (`TARGET_UNKNOWN`): phần đề xuất đọc liên kết đã
  ghi đúng như lần chạy đọc nó.

Notion không có số phiên bản để nêu trong lần thay nội dung, nên khác với Confluence, không gì từ
chối một chỗ sửa mà một người làm giữa lần đọc và lần ghi của ReleaseFlow, một khoảng chừng một
yêu cầu; khi đó lần thay nội dung thắng, và lịch sử trang của Notion giữ nội dung của người đó. Một
bản sửa thất bại có thể được chạy lại, và lần chạy lại đọc trang lần nữa. Một lần thay nội dung
không ai biết kết quả (một `5xx`, mà Notion nói có thể vẫn đã lưu, hoặc kết nối mất sau khi đã gửi)
là không rõ; chạy lại nó kèm xác nhận gửi trùng sẽ đọc trước và, khi integration vẫn là người sửa
gần nhất, thay nội dung lần nữa. Notion không cho biết lời gọi nào đã ghi trang, nên lần thay thứ
hai vẫn được thực hiện kể cả khi lần đầu đã tới nơi; nó ghi cùng một nội dung, và lịch sử trang
cho thấy hai lần sửa.

Sửa trang cần các quyền **Read content** và **Update content** của integration, bên cạnh **Insert
content**, và trang vẫn phải được chia sẻ với nó. Bật quy tắc không kiểm tra các quyền này: thiếu
quyền làm bản sửa thất bại với `notion_rejected`, và không gì được ghi.

Bản sửa phải chờ khi ReleaseFlow còn đang gỡ [liên kết do Notion tự thêm](#the-links-notion-adds) khỏi
trang đó: nhiều nhất một phút, hoặc năm phút nếu ReleaseFlow đã dừng giữa chừng.

![Trang Notion của contributor được thay nội dung khi hiệu chỉnh: dòng "Corrected on 24 December 2026", rồi bản 2; Activity cho thấy integration ReleaseFlow đã sửa và tạo trang](assets/automation/a-19-correction-notion.webp)

## REST {#rest}

REST client làm được những việc tương tự, gửi cookie phiên đăng nhập và CSRF token của phiên đã
đăng nhập kèm mọi thao tác ghi. Đăng nhập như [REST API](api.md#sessions-and-csrf) hướng dẫn,
việc này đặt sẵn `BASE`, `JAR` và `TOKEN`:

```bash
# BASE, JAR, and TOKEN as set in REST API → Sessions and CSRF
curl -s -b "$JAR" -H "X-CSRF-TOKEN: $TOKEN" -H 'Content-Type: application/json' \
  -d '{"name":"Announce","triggerType":"RELEASE_PUBLISHED","projectId":"<project>",
       "actions":[{"actionType":"SLACK","audienceId":"<audience>","language":"en",
                   "secret":"https://hooks.slack.com/services/T0/B0/secret"}]}' \
  "$BASE/api/automation/rules"
curl -s -b "$JAR" -H "X-CSRF-TOKEN: $TOKEN" -X POST "$BASE/api/automation/rules/<rule>/enable"
curl -s -b "$JAR" -H "X-CSRF-TOKEN: $TOKEN" -H 'Content-Type: application/json' \
  -d '{"releaseId":"<release>","requestId":"<uuid you choose>"}' \
  "$BASE/api/automation/rules/<rule>/execute"
curl -s -b "$JAR" "$BASE/api/automation/runs?page=0&size=20"
curl -s -b "$JAR" -H "X-CSRF-TOKEN: $TOKEN" -H 'Content-Type: application/json' \
  -d '{"confirmUnknown":true}' "$BASE/api/automation/runs/<run>/retry"
```

Tất cả endpoint, đều chỉ dành cho quản trị viên:

```text
GET    /api/automation/rules
POST   /api/automation/rules                                   (201; a webhook rule's path and secret are in this response only)
GET    /api/automation/rules/{ruleId}
PUT    /api/automation/rules/{ruleId}                          (an empty secret keeps the stored one)
DELETE /api/automation/rules/{ruleId}                          (archives it)
POST   /api/automation/rules/{ruleId}/enable
POST   /api/automation/rules/{ruleId}/disable
POST   /api/automation/rules/{ruleId}/execute                  {"releaseId", "requestId"} (202)
GET    /api/automation/rules/{ruleId}/corrections?releaseId=   (những gì một bản sửa có thể gửi)
POST   /api/automation/rules/{ruleId}/corrections              {"releaseId", "requestId", "ruleActionIds", "reason"} (202)
POST   /api/automation/rules/{ruleId}/webhook-secret/rotate    (the new secret, once)
POST   /api/automation/rules/cron-preview                      {"cronExpression", "cronTimeZone"}
GET    /api/automation/runs?page=0&size=20
GET    /api/automation/runs/{runId}
POST   /api/automation/runs/{runId}/retry                      {"confirmUnknown"}
POST   /api/automation/runs/{runId}/cancel
```

Một quy tắc là `{"name", "triggerType", "projectId", "releaseId", "cronExpression",
"cronTimeZone", "daysBefore", "actions"}`, chỉ gồm các trường mà trigger của nó dùng. Một action
là `{"actionType", "audienceId", "language", "secret"}` cộng các trường riêng của nó:
`recipients` cho email, `parentPageId` cho Notion, `siteUrl`, `email`, `spaceId` và
`parentPageId` cho Confluence, và `subdomain`, `clientId`, `sectionId` và `userSegmentId` cho
Zendesk. Khi sửa một quy tắc, action đã có sẵn gửi kèm `id` của nó; chỉ khi đó một `secret` để
trống mới giữ lại secret đã lưu, còn action gửi đi mà không có `id` là một action mới và cần
secret của nó một lần nữa.

`POST /{id}/execute` trả về `202` kèm lần chạy. Request ID do bạn chọn, và là lời cam kết rằng một
lần lặp lại là cùng một lần chạy chứ không phải một lần gửi thứ hai.
`DELETE /api/automation/rules/{id}` lưu trữ một quy tắc, việc này huỷ các lần chạy chưa xong của
nó và giải phóng tên của nó. `GET /api/automation/runs` trả về
`{"items", "page", "size", "total"}`, với `size` từ 1 đến 100. Mỗi action của một lần chạy có
`noteRevision`, là bản sửa đổi của note mà nó mang theo
([ADR-0046](adr/0046-correcting-a-published-note.md)), hoặc `null` khi nó không mang note nào;
một lần chạy có từ trước khi có bản sửa đổi đã mang bản sửa đổi `1`. Action Notion còn có
`linkCleanup`, là `{"status", "removed", "remaining", "reason", "completedAt"}`, hoặc `null` khi note
không có tên nào mà Notion có thể biến thành liên kết; xem
[liên kết do Notion tự thêm](#the-links-notion-adds). `remaining` là `null` khi không còn liên kết nào,
hoặc khi không ai biết còn bao nhiêu. `removed` là `null` cho tới khi việc gỡ kết thúc, và khi không ai
biết việc gỡ đã đi đến đâu.

`GET /{id}/corrections?releaseId=` trả về `{"ruleId", "releaseId", "releaseVersion", "items",
"suggestedReason"}`. Mỗi mục là `{"ruleActionId", "position", "actionType", "audienceName",
"language", "kind", "unavailable", "picked", "carriedRevision", "latestRevision"}`, trong đó
`kind` là `CORRECTION` hoặc `FIRST_DELIVERY` với một action được đề xuất và `null` nếu không, còn
`unavailable` là `null` với một action được đề xuất, hoặc `AUDIENCE_RETIRED`, `NOT_SUPPORTED`,
`UNKNOWN`, `IN_PROGRESS`, `NOTHING_FOR_AUDIENCE`, `NEVER_DELIVERED`, `TARGET_UNKNOWN`,
`OTHER_SITE` hay `NOTHING_NEWER`.
`POST /{id}/corrections` trả về `202` kèm lần chạy, có `triggerType` là `CORRECTION` và `reason`
là lý do đã nhập; request ID làm một lần lặp lại thành cùng một lần chạy, như với `execute`. Mỗi
action của một lần chạy sửa có `kind`, `CORRECTION` hoặc `FIRST_DELIVERY`, và `null` ở mọi lần
chạy khác; một bản sửa còn có `correctsRevision`, bản sửa đổi mà lần gửi nó thay thế đã mang theo,
là `null` ở mọi action khác. `triggerType` của một quy tắc không bao giờ là `CORRECTION`.

Lời từ chối của action changelog công khai là `public_changelog_conflict`, được ghi trên action
chứ không trả về cho ai; xem [Changelog công khai](#public-changelog). Tương tự, một action mà
release của nó không có release note sẵn sàng cho audience và ngôn ngữ của action sẽ thất bại với
`release_note_missing` khi worker tới lượt nó; release vẫn được publish dù thế nào.
Một action không kết nối được tới nơi nhận thất bại với `destination_unreachable`, và chạy lại
lần chạy của nó không cần `confirmUnknown` ([Lần chạy](#runs)).
Một action bị bỏ qua có trạng thái `SKIPPED`, với lý do trong `errorCode` là `audience_retired`
hoặc `nothing_for_audience` ([Lần chạy](#runs)); bỏ qua không phải là lời từ chối và không có
Problem Details.

Các lời từ chối mang mã cố định:

| Trạng thái | Mã |
| --- | --- |
| `404` | `automation_rule_not_found`, `automation_run_not_found` — kể cả với quy tắc hoặc lần chạy của Organization khác, không bao giờ là `403`, và với quy tắc đã lưu trữ: `GET`, `PUT`, bật, tắt và `DELETE` một quy tắc như vậy đều trả `404 automation_rule_not_found` |
| `409` | `automation_rule_name_taken`, `automation_rule_unavailable`, `automation_github_source_missing`, `automation_email_not_configured`, `automation_run_not_retryable`, `automation_unknown_needs_confirmation`, `automation_release_not_published`, `automation_scheduled_action_unsupported`, `automation_webhook_rule_required`, `automation_audience_retired`, `automation_correction_not_offered` (phần chi tiết nêu action và lý do) |
| `400`, quy tắc | `automation_action_required`, `automation_project_not_found`, `automation_audience_not_found`, `automation_language_not_configured`, `automation_secret_not_allowed`, `automation_request_id_required`, `automation_trigger_invalid`, `invalid_automation_run_page` |
| `400`, bản sửa | `automation_correction_action_unknown`, `automation_correction_languages_mixed`, và lỗi kiểm tra khi thiếu hay quá dài `reason` hoặc không có `ruleActionIds`; một quy tắc đang tắt, hoặc của project khác, là `409 automation_rule_unavailable` |
| `400`, lịch | `automation_cron_invalid`, `automation_cron_time_zone_invalid`, `automation_cron_no_occurrence`, `automation_cron_release_required`, `automation_reminder_days_invalid` |
| `400`, Slack và email | `automation_slack_webhook_required`, `automation_slack_webhook_invalid`, `automation_email_recipients_required`, `automation_email_recipient_invalid` |
| `400`, Notion và Confluence | `automation_notion_parent_required`, `automation_notion_parent_invalid`, `automation_notion_token_required`, `automation_confluence_site_required`, `automation_confluence_site_invalid`, `automation_confluence_email_required`, `automation_confluence_email_invalid`, `automation_confluence_space_required`, `automation_confluence_space_invalid`, `automation_confluence_parent_invalid`, `automation_confluence_token_required` |
| `400`, Teams và Zendesk | `automation_teams_webhook_required`, `automation_teams_webhook_invalid`, `automation_zendesk_subdomain_required`, `automation_zendesk_subdomain_invalid`, `automation_zendesk_client_id_required`, `automation_zendesk_client_secret_required`, `automation_zendesk_section_required`, `automation_zendesk_section_invalid`, `automation_zendesk_user_segment_invalid` |

Các đường dẫn webhook có chữ ký không dùng phiên đăng nhập, và từ chối với
`webhook_signature_invalid` (`401`), `webhook_payload_too_large` (`413`) hoặc
`webhook_payload_malformed` (`400`). Xem [ADR-0020](adr/0020-automation-rules-and-runs.md) và
[ADR-0021](adr/0021-scheduled-and-signed-automation-triggers.md).

## Changelog công khai {#public-changelog}

Một quy tắc có action **Changelog công khai** publish release note trên những trang do chính
ReleaseFlow phục vụ, cho những người không có tài khoản:

| Địa chỉ | Là gì |
| --- | --- |
| `/changelog/{slug}` | Các release note của Organization, mới nhất trước, cache trong năm phút |
| `/changelog/{slug}/releases/{entry}` | Một release note ở bản sửa đổi mới nhất, cố định vĩnh viễn, cache trong năm phút kèm ETag |
| `/changelog/{slug}/releases/{entry}/revisions/{n}` | Một bản sửa đổi đã bị một lần sửa thay thế, cache trong một ngày và không bao giờ được lập chỉ mục |
| `/changelog/{slug}/rss.xml` | RSS 2.0 với 50 mục mới nhất: các release note, và các lần sửa chúng |

`{slug}` là địa chỉ của Organization: một nhãn DNS, tạo từ tên của nó khi bạn đăng ký. Thẻ
**Changelog công khai** trên trang Project hiển thị nó và cho phép quản trị viên đổi nó — việc
này dời changelog đi chỗ khác, nên các liên kết đã chia sẻ sẽ không còn dùng được.
`GET`/`PUT /api/organization/slug` làm việc tương tự, và trả về `400 organization_slug_invalid`
hoặc `409 organization_slug_taken`.

Mỗi mục là một bản chụp: tên Organization, project, phiên bản, audience, và release note đúng như
lúc được publish. Sau đó không có gì sửa hay xoá được nó, kể cả SQL trực tiếp; một lần sửa là
một bản sửa đổi nằm bên cạnh nó (xem [Một mục đã sửa](#a-corrected-entry)). Publish lại đúng
release note đó không tốn gì — action tìm thấy mục của chính nó và thành công — còn một quy tắc
định publish nội dung *khác* cho một release, audience và ngôn ngữ đã công khai sẽ thất bại với
`public_changelog_conflict`, thay vì viết đè lên thứ mà ai đó có thể đã đọc. Action changelog
công khai không cần secret hay cấu hình, và không dùng được cho quy tắc chạy theo lịch.

![Một mục public changelog, đọc khi không đăng nhập](assets/automation/a-10-changelog-entry.webp)

Một release được publish cho một audience bằng nhiều ngôn ngữ, mỗi ngôn ngữ một action, là một
thẻ duy nhất trên `/changelog/{slug}`: thẻ mở bằng ngôn ngữ được publish trước, và liệt kê mọi
ngôn ngữ dưới dạng liên kết gọi bằng chính ngôn ngữ đó, như *English* và *Tiếng Việt*, kèm
`hreflang` và `lang`, và được đánh dấu **Đã sửa** khi mục đó có một lần sửa. Trang riêng của một
mục ghi rõ ngôn ngữ của nó và không liệt kê các ngôn ngữ khác. Phần khung quanh một release note
theo ngôn ngữ giao diện của người đọc, nên `<html lang>` là ngôn ngữ đó, còn bản thân release note
mang ngôn ngữ của mục. `ETag` của một mục ghi mục đó, bản sửa đổi của nó, ngôn ngữ giao diện đó,
và bản build phục vụ nó, như `"{entry}-1-en-9ce1462536ce"`: người đọc đổi ngôn ngữ sẽ nhận trang
bằng ngôn ngữ mới, chứ không phải `304` cho ngôn ngữ cũ, và sau mỗi lần triển khai mọi người đọc
nhận lại trang một lần, vì template hay stylesheet của nó có thể đã đổi. Bản build là một mã băm
ngắn của phiên bản và commit của ReleaseFlow, nên tag không cho biết một bản triển khai chạy phiên
bản nào.

![Changelog công khai bằng tiếng Việt, mới nhất trước: mỗi release một thẻ với liên kết English và Tiếng Việt](assets/automation/a-9-public-changelog.webp)

Đặt `RELEASEFLOW_PUBLIC_BASE_URL` là địa chỉ dùng để truy cập hệ thống triển khai này (mặc định
`http://localhost:8080`); mọi liên kết công khai — URL chuẩn, các mục RSS, địa chỉ mà một lần chạy
báo lại — đều được dựng từ nó, không bao giờ từ header `Host` của request.

Đặt thêm `RELEASEFLOW_PUBLIC_CHANGELOG_BASE_DOMAIN` sẽ phục vụ mỗi Organization tại
`https://{slug}.{that domain}/`, với `/releases/{entry}`, `/releases/{entry}/revisions/{n}` và
`/rss.xml` bên dưới. Chỉ GET được
định tuyến theo cách đó, chỉ cho đúng một nhãn ngay dưới domain, và bạn tự lo wildcard DNS cùng
TLS. Để trống thì changelog chỉ trả lời theo đường dẫn.

### Một mục đã sửa {#a-corrected-entry}

Một release note đã publish có thể được sửa bằng một bản sửa đổi mới
([ADR-0046](adr/0046-correcting-a-published-note.md);
xem [Sửa một release note đã publish](release-notes.md#correcting-a-published-note)). Chỉ một lần
chạy sửa mới thêm được bản sửa đổi vào một mục công khai, và bản thân mục không bao giờ thay đổi:
văn bản đã sửa, lý do mà lần chạy sửa đưa ra, và thời điểm là một bản sửa đổi nằm bên cạnh nó, còn
bản sửa đổi 1 là mục đúng như lúc được publish. Xem [Gửi một bản sửa](#delivering-a-correction).

- **Gửi nó.** Một bản sửa thêm bản sửa đổi tiếp theo vào mục mà lần gửi gần nhất của quy tắc đã
  tạo. Cùng một bản sửa đổi được gửi hai lần, hoặc một lần chạy lại của action đã ghi bản sửa đổi
  của nó, chính là bản sửa đổi đã có. Một mục đã hiển thị bản sửa đổi này bằng câu chữ khác, hoặc
  một bản mới hơn, thất bại với `public_changelog_conflict`, nên người đọc không bao giờ nhận nội
  dung cũ hơn. Mọi lần chạy khác gặp một mục đã sửa được so với bản sửa đổi mới nhất của nó: cùng
  câu chữ là chính mục đó, còn câu chữ khác thất bại với `public_changelog_conflict`.

- **Địa chỉ của mục hiển thị bản sửa đổi mới nhất**, dưới một dòng bằng chính ngôn ngữ của mục,
  như *Đã sửa vào ngày 15 tháng 11 năm 2026: {lý do}* hoặc *Corrected on 15 November 2026:
  {reason}*, ghi ngày theo UTC như ngày publish. Bên dưới release note, **Các bản sửa đổi trước**
  liên kết tới từng bản mà nó đã thay thế. Trang được cache dạng `public, max-age=300`, nên một
  lần sửa đến với người đọc trong vòng năm phút, kèm `ETag` là
  `"{entry}-{revision}-{language}-{build}"`.
- **Một bản sửa đổi trước** trả lời tại `…/releases/{entry}/revisions/{n}` với mọi `n` nhỏ hơn bản
  mới nhất. Nó cho biết bản sửa đổi nào đã thay thế nó và vào lúc nào, không bao giờ cho biết bản
  nào là mới nhất lúc này, nên nó không bao giờ thay đổi: `public, max-age=86400, immutable`. Nó
  yêu cầu công cụ tìm kiếm không lập chỉ mục nó, bằng `<meta name="robots" content="noindex">` và
  `X-Robots-Tag: noindex`, để tìm kiếm dẫn tới mục. Mọi số khác, kể cả bản mới nhất, một số quá
  lớn để đếm, hay một số viết với số 0 ở đầu, đều là `404` không được cache công khai: nó có thể
  trở thành một bản sửa đổi sau lần sửa tiếp theo.
- **Feed có thêm một mục cho mỗi lần sửa**, với *(corrected)* trong tiêu đề, liên kết tới mục,
  thời điểm sửa làm `pubDate`, và phần mô tả bắt đầu bằng dòng sửa. `guid` của nó là
  `{địa chỉ của mục}#revision-{n}` với `isPermaLink="false"`. Mục mà feed đã có từ lúc publish vẫn
  giữ nguyên: RSS 2.0 không có cách nói một mục đã thay đổi, và trình đọc đã thấy một `guid`
  sẽ không hiển thị nó lần nữa.
- **Lý do là văn bản của một người**, và được hiển thị dưới dạng văn bản: được escape trên trang,
  và được escape một lần vào HTML của phần mô tả, rồi feed mã hoá HTML đó như mọi phần mô tả khác.
- **Không trang nào nêu tên người** đã yêu cầu lần sửa.

![Một entry changelog công khai đã sửa: dòng "Đã sửa vào…" kèm lý do của lần chạy, phía trên bản sửa đổi 3 ("dbvault-cli", "Endpoint"), và liên kết tới bản sửa đổi 1 như lúc publish](assets/automation/a-16-corrected-entry.webp)
