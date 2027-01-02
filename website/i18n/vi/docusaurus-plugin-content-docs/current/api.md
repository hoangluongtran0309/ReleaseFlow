# REST API

REST API làm được mọi việc mà các trang làm được, thông qua cùng các service của ứng dụng. Trang
này trình bày các quy ước và liệt kê mọi endpoint; mỗi hướng dẫn được liên kết bên dưới mô tả
đầy đủ body và hành vi của các endpoint thuộc về nó.

## Phiên đăng nhập và CSRF {#sessions-and-csrf}

REST client dùng cùng chính sách phiên đăng nhập và CSRF như các trang do server dựng. Mọi thao
tác ghi đều cần CSRF token, và bảo vệ CSRF không bao giờ bị tắt: những đường dẫn duy nhất được
miễn là các endpoint webhook có chữ ký dưới `/webhooks/`, vốn không mang cookie và thay vào đó tự
chứng minh bằng một HMAC trên request. Xem [ADR-0023](adr/0023-scoped-csrf-exemptions.md).

Không có API token: một script đăng nhập với tư cách một người, bằng email và mật khẩu của
người đó, rồi giữ cookie phiên đăng nhập.

1. Gọi `GET /api/csrf` và giữ cookie phiên đăng nhập mà nó đặt. Nó trả về
   `{"headerName": "X-CSRF-TOKEN", "parameterName": "_csrf", "token"}`.
2. Gửi token trong header đó kèm mọi `POST`, `PUT` và `DELETE`, ví dụ
   `POST /api/registrations`.
3. Đăng nhập qua `POST /login` với các trường biểu mẫu `email`, `password` và token.
   Nó trả về một redirect, không bao giờ là JSON: tới `/` khi thành công, và tới
   `/login?error` khi thất bại.
4. **Lấy token mới.** Đăng nhập thay phiên đăng nhập và token của nó, nên token ở bước 1
   giờ bị từ chối với `403 access_denied`.
5. Đọc danh tính đang đăng nhập từ `GET /api/session`.

Với `curl` và `jq`:

```bash
BASE=http://localhost:8080
JAR=$(mktemp)
csrf() { curl -s -c "$JAR" -b "$JAR" "$BASE/api/csrf" | jq -r .token; }

curl -s -c "$JAR" -b "$JAR" -o /dev/null -w '%{redirect_url}\n' \
  -H "X-CSRF-TOKEN: $(csrf)" \
  --data-urlencode "email=$RELEASEFLOW_EMAIL" \
  --data-urlencode "password=$RELEASEFLOW_PASSWORD" \
  "$BASE/login"            # prints $BASE/ when it worked, $BASE/login?error otherwise

TOKEN=$(csrf)               # the signed-in session's token
curl -s -b "$JAR" "$BASE/api/session"
curl -s -b "$JAR" -c "$JAR" -H "X-CSRF-TOKEN: $TOKEN" \
  -H 'Content-Type: application/json' -d '{"name": "Website"}' "$BASE/api/projects"
```

![Chạy các lệnh trên với một deployment: CSRF token, đăng nhập, session và một Project mới](assets/api/api-1-session.gif)

Một phiên đăng nhập kết thúc sau 30 phút không có request nào, khi ứng dụng khởi động lại, và
ở request tiếp theo khi [vai trò của người đó thay đổi hoặc họ bị
xoá](workspace.md#change-a-role-or-remove-a-member); sau đó, mọi lời gọi trả về `401 authentication_required` cho tới khi script đăng nhập lại.
`POST /logout` kết thúc phiên ngay lập tức. Đặt `RELEASEFLOW_SESSION_COOKIE_SECURE=true` mỗi
khi ứng dụng được phục vụ qua HTTPS.

Organization luôn lấy từ người đang đăng nhập, không bao giờ từ body của request. Tài nguyên của
Organization khác được báo là không tìm thấy, không bao giờ là bị cấm.

## Lỗi {#errors}

Mọi lỗi dưới `/api` đều là `application/problem+json` với một `code` cố định:

```json
{
  "title": "Release not found",
  "status": 404,
  "detail": "…",
  "code": "release_not_found"
}
```

`title` và `detail` được viết bằng [ngôn ngữ giao diện](workspace.md#interface-language) của
người đọc; **`code` không bao giờ thay đổi**, nên bên gọi cần so khớp theo nó. Lỗi kiểm tra dữ liệu có
thêm `errors`, một map từ tên trường tới thông báo.
Lỗi MVC có trường `instance` chứa đường dẫn yêu cầu, bỏ phần query. Nếu yêu cầu API được
chuyển tới controller xử lý lỗi, `instance` là `/error`. Lỗi xác thực và từ chối truy cập
do bộ lọc bảo mật trả về trực tiếp không có trường `instance`.

| Trạng thái | Mã có thể đến từ bất kỳ endpoint nào |
| --- | --- |
| `400` | `validation_failed` (thiếu trường hoặc giá trị nằm ngoài khoảng cho phép), `malformed_request` (không đọc được body), `invalid_parameter` (một tham số trên đường dẫn hoặc query bị thiếu hoặc không chuyển đổi được, chẳng hạn một ID không phải UUID) |
| `401` | `authentication_required` (chưa có phiên đăng nhập) |
| `403` | `access_denied` (endpoint dành cho quản trị viên, hoặc CSRF token thiếu hay đã cũ) |
| `404` | `not_found` (không có địa chỉ đó) |
| `405` | `method_not_allowed` (địa chỉ không nhận phương thức đó) |
| `415` | `unsupported_media_type` (địa chỉ không đọc body thuộc kiểu đó) |
| `500` | `internal_error` (một lỗi ReleaseFlow không lường trước; body không bao giờ chứa exception gây ra nó) |

Một trạng thái mà không endpoint nào tự trả, chẳng hạn một `4xx` từ servlet container, là
`request_failed`.

## Độ ổn định {#stability}

ReleaseFlow chưa phát hành phiên bản nào. Phiên bản tuân theo Semantic Versioning, và một thay
đổi không tương thích ở một endpoint được ghi là `BREAKING CHANGE`, làm tăng phiên bản major
(xem [Releasing](../CONTRIBUTING.md#releasing)). `code` của một lỗi không bao giờ thay đổi. Một
bản phát hành minor chỉ thêm vào phản hồi: trường mới nằm bên cạnh trường mà bên gọi đang đọc
chứ không đổi hình dạng của nó. Ví dụ, một thay đổi vẫn giữ `audienceNarratives` là map từ mã
audience tới nội dung narrative, còn `audienceNarrativeDetails` bên cạnh cho biết `relevance`,
`headline` và `body` của từng narrative, cùng `leftOut`, câu cuối mà bộ lọc đã bỏ, chỉ khi có
([Mỗi audience đọc gì](release-notes.md#what-each-audience-reads)), và `evidence`, đoạn AI trích, rỗng
khi AI không trích được đoạn nào có thật và vắng mặt khi AI không được hỏi
([Narrative dựa vào đâu](changes.md#what-a-narrative-rests-on));
Sửa tóm tắt nhận cả hai dạng trong `narratives`, và không bao giờ nhận `leftOut` hay `evidence`. Tương tự, một release có thêm `glossaries`, và
mỗi note có thêm `glossaryStatus` và `glossaryReason`, bên cạnh các trường vốn có
([Bảng thuật ngữ](release-notes.md#glossary)), và mỗi note, bản sửa đổi và bản xem trước của một
lần sửa có thêm `foreignWords`, là `null` khi không kiểm tra
([Những từ có thể không phải tiếng Việt](release-notes.md#words-that-may-not-be-vietnamese)). Một thay đổi có thêm `security`, một release có
thêm `upgradeGuideUrl`, `previousReleaseId` và `previousVersion`, và một audience có thêm
`footerTemplateBody` và `footerTemplateVariants`; request bỏ các trường mới này vẫn chạy như trước
([Phần cuối](release-notes.md#footer)). API không có tiền tố phiên bản và không có tài liệu OpenAPI; trang này và các hướng dẫn chính là
phần mô tả của nó. Chỉ `GET /api/automation/runs` có phân trang; mọi danh sách khác, kể cả
Change Inbox, trả về toàn bộ trong một lần.

## Endpoint {#endpoints}

Vai trò: **công khai** không cần phiên đăng nhập; **thành viên** cần một người bất kỳ đã đăng
nhập; **quản trị viên** cần một quản trị viên.

### Tài khoản và Organization — [Workspace](workspace.md) {#account-and-organization--workspace}

| Phương thức và đường dẫn | Vai trò |
| --- | --- |
| `GET /api/status` | công khai |
| `GET /api/csrf` | công khai |
| `POST /api/registrations` | công khai |
| `GET /api/session` | thành viên |
| `GET /api/me/ui-locale`, `PUT /api/me/ui-locale` | thành viên |
| `GET /api/organization/output-language` | thành viên |
| `PUT /api/organization/output-language` | quản trị viên |
| `GET /api/organization/slug` | thành viên |
| `PUT /api/organization/slug` | quản trị viên |
| `GET /api/members`, `GET /api/members/changes` | quản trị viên |
| `PUT /api/members/{memberId}/role`, `DELETE /api/members/{memberId}` | quản trị viên |
| `GET /api/invitations`, `POST /api/invitations` | quản trị viên |
| `POST /api/invitations/{invitationId}/reissue` | quản trị viên |
| `DELETE /api/invitations/{invitationId}` | quản trị viên |
| `POST /api/public/invitations/inspect`, `POST /api/public/invitations/accept` | công khai |

### Project và nguồn — [Nguồn](sources.md) {#projects-and-sources--sources}

| Phương thức và đường dẫn | Vai trò |
| --- | --- |
| `GET /api/projects`, `POST /api/projects` | thành viên |
| `GET /api/projects/{projectId}/sources`, `GET /api/projects/{projectId}/sources/{sourceId}` | thành viên |
| `POST /api/projects/{projectId}/sources` | quản trị viên |
| `PUT /api/projects/{projectId}/sources/{sourceId}/token` | quản trị viên |
| `POST /api/projects/{projectId}/sources/{sourceId}/webhook-secret`, `PUT /api/projects/{projectId}/sources/{sourceId}/webhook-secret` | quản trị viên |
| `POST /api/projects/{projectId}/sources/{sourceId}/disconnect`, `POST /api/projects/{projectId}/sources/{sourceId}/reconnect` | quản trị viên |
| `GET /api/projects/{projectId}/imports` | thành viên |
| `POST /api/projects/{projectId}/sources/{sourceId}/imports` | quản trị viên |
| `POST /api/projects/{projectId}/sources/{sourceId}/imports/resume` | quản trị viên |

### Thay đổi — [Thay đổi và review](changes.md) {#changes--changes-and-review}

| Phương thức và đường dẫn | Vai trò |
| --- | --- |
| `GET /api/projects/{projectId}/changes` | thành viên |
| `POST /api/projects/{projectId}/changes/{changeId}/review` | thành viên |
| `POST /api/projects/{projectId}/changes/{changeId}/exclusion` | quản trị viên |
| `DELETE /api/projects/{projectId}/changes/{changeId}/exclusion` | quản trị viên |
| `POST /api/projects/{projectId}/changes/{changeId}/ai-classification` | thành viên |
| `POST /api/projects/{projectId}/changes/{changeId}/missing-narratives` | thành viên |
| `GET /api/projects/{projectId}/duplicate-candidates` | thành viên |
| `POST /api/projects/{projectId}/duplicate-candidates/{candidateId}/decision` | thành viên |
| `GET /api/projects/{projectId}/sensitive-paths` | thành viên |
| `PUT /api/projects/{projectId}/sensitive-paths` | quản trị viên |
| `GET /api/projects/{projectId}/context` | thành viên |
| `PUT /api/projects/{projectId}/context` | quản trị viên |
| `GET /api/categories` | thành viên |
| `POST /api/categories` | quản trị viên |
| `PUT /api/categories/{categoryId}`, `DELETE /api/categories/{categoryId}` | quản trị viên |
| `POST /api/categories/{categoryId}/unarchive` | quản trị viên |
| `GET /api/category-suggestions` | quản trị viên |
| `POST /api/category-suggestions/{suggestionId}/decision` | quản trị viên |

Mỗi thay đổi của `GET …/changes`, và của `GET …/releases/{releaseId}` của một release, có `reviews`:
mọi lần review của nó, mới nhất trước ([ADR-0048](adr/0048-keeping-every-review-of-a-change.md)). Một
lần review có `reviewerId`, `reviewerName`, `reviewedAt`, `origin`, `releaseId`, `releaseVersion`,
`decision`, `note`, `foldedChangeId`, `category` (`code` và `displayName`), `breaking`, `security` và
`corrected`. `origin` là `INBOX`, `RELEASE_DECISION`, `RELEASE_FOLD` hoặc `RECORDED_BEFORE_HISTORY`,
một mã không bao giờ được dịch; giá trị cuối là thay đổi được review trước khi lịch sử được giữ, như
lúc đó, với `corrected` là `null`. Các trường không áp dụng cho nguồn gốc của lần review là `null`. Các
phản hồi khác trả về một thay đổi thì không có `reviews`.

### Release và release note — [Release note](release-notes.md) {#releases-and-notes--release-notes}

| Phương thức và đường dẫn | Vai trò |
| --- | --- |
| `GET /api/projects/{projectId}/releases`, `POST /api/projects/{projectId}/releases` | thành viên |
| `GET`, `PUT`, `DELETE /api/projects/{projectId}/releases/{releaseId}` | thành viên |
| `PUT /api/projects/{projectId}/releases/{releaseId}/schedule` | thành viên |
| `GET /api/projects/{projectId}/releases/{releaseId}/available-changes` | thành viên |
| `POST /api/projects/{projectId}/releases/{releaseId}/changes` | thành viên |
| `DELETE /api/projects/{projectId}/releases/{releaseId}/changes/{changeId}` | thành viên |
| `POST /api/projects/{projectId}/releases/{releaseId}/request-review` | thành viên |
| `POST /api/projects/{projectId}/releases/{releaseId}/linked-issues/acceptance` | thành viên |
| `PUT /api/projects/{projectId}/releases/{releaseId}/folding-suggestions/{trackerChangeId}/decision` | thành viên; `EXCLUDE` quản trị viên |
| `POST /api/projects/{projectId}/releases/{releaseId}/folds` | thành viên; `EXCLUDE` quản trị viên |
| `PUT /api/projects/{projectId}/releases/{releaseId}/changes/{changeId}/decision` | thành viên |
| `PUT /api/projects/{projectId}/releases/{releaseId}/changes/{changeId}/summary` | thành viên |
| `POST /api/projects/{projectId}/releases/{releaseId}/approve` | thành viên |
| `POST /api/projects/{projectId}/releases/{releaseId}/return-to-draft` | thành viên |
| `POST /api/projects/{projectId}/releases/{releaseId}/publish` | thành viên |
| `POST /api/projects/{projectId}/releases/{releaseId}/translations/retry` | thành viên |
| `GET /api/projects/{projectId}/releases/{releaseId}/note-previews` | thành viên |
| `GET /api/projects/{projectId}/releases/{releaseId}/notes` | thành viên |
| `PUT /api/projects/{projectId}/releases/{releaseId}/notes/{noteId}` | thành viên |
| `GET /api/projects/{projectId}/releases/{releaseId}/notes/{noteId}/download` | thành viên |
| `GET /api/projects/{projectId}/releases/{releaseId}/notes/{noteId}/revisions` | thành viên |
| `POST /api/projects/{projectId}/releases/{releaseId}/notes/{noteId}/revisions` | quản trị viên |
| `GET /api/projects/{projectId}/releases/{releaseId}/notes/{noteId}/correction-preview` | thành viên |
| `POST /api/projects/{projectId}/releases/{releaseId}/notes/{noteId}/translations` | quản trị viên |
| `GET /api/projects/{projectId}/releases/{releaseId}/notes/{noteId}/revisions/{revision}` | thành viên |
| `GET /api/projects/{projectId}/releases/{releaseId}/term-checks` | thành viên |
| `POST /api/projects/{projectId}/releases/{releaseId}/term-checks` | quản trị viên |
| `GET /api/projects/{projectId}/release-assignments` | thành viên |
| `GET /api/audiences`, `POST /api/audiences` | quản trị viên |
| `GET`, `PUT`, `DELETE /api/audiences/{audienceId}` | quản trị viên |
| `PUT /api/audiences/{audienceId}/templates/{language}` | quản trị viên |
| `POST /api/audiences/{audienceId}/retire`, `POST /api/audiences/{audienceId}/restore` | quản trị viên |
| `POST /api/audiences/{audienceId}/reset-to-preset` | quản trị viên |
| `POST /api/audiences/preview` | quản trị viên |
| `GET /api/organization/release-languages` | thành viên |
| `PUT /api/organization/release-languages` | quản trị viên |
| `GET /api/glossary`, `GET /api/glossary/suggestions` | thành viên |
| `POST /api/glossary/kept-terms`, `DELETE /api/glossary/kept-terms/{termId}` | quản trị viên |
| `POST /api/glossary/translations`, `DELETE /api/glossary/translations/{translationId}` | quản trị viên |

Chi tiết Release trả về `publicationActionWarnings`. Khi Release ở trạng thái `APPROVED`,
danh sách gồm những Action trong các quy tắc Publish đang bật cho Project này hoặc toàn bộ
Organization mà worker sẽ bỏ qua hoặc đánh dấu thất bại khi kiểm tra Release note, và những
Action sau một lần thất bại như vậy mà lượt chạy sẽ không bao giờ tới. Mỗi dòng có `ruleId`,
`ruleName`, `ruleActionId`, `position` (bắt đầu từ 0), `actionType`, `audienceId`, `audienceName`,
`language`, `outcome`, `reason` và `stopsLaterActions`. Các Action của mỗi quy tắc được xét theo
thứ tự, giả định các lần gửi trước đó thành công, cho tới dòng `FAILED` đầu tiên, dòng duy nhất có
`stopsLaterActions: true`. Mọi Action sau đó của quy tắc là `NOT_REACHED`, dù nếu được chạy tới
thì nó sẽ làm gì, kể cả khi nó sẽ gửi được. Các quy tắc theo thứ tự Publish và các Action theo
thứ tự trong quy tắc.

| `outcome` | `reason` | Khi nào |
| --- | --- | --- |
| `SKIPPED` | `audience_retired` | Audience đã ngừng dùng, kể cả khi chưa có Release note. |
| `FAILED` | `release_note_missing` | Audience đang dùng nhưng không có Release note bằng ngôn ngữ này. Lượt chạy của quy tắc này dừng tại đây. |
| `SKIPPED` | `nothing_for_audience` | Release note đã sẵn sàng, vẫn theo Template và không có thay đổi nào liên quan tới Audience này. |
| `NOT_REACHED` | `null` | Một Action trước đó trong cùng quy tắc thất bại. |

Action `NOT_REACHED` không bao giờ được thử: lượt chạy của nó kết thúc `FAILED` và Action vẫn ở
`PENDING`, chưa lần thử nào. Chạy lại lượt chạy chỉ đặt lại Action thất bại, và lần thứ hai nó
vẫn không có Release note, vì lượt chạy giữ các Release note nó lấy lúc được tạo; các Action sau
nó chỉ được nhận khi Action đó thành công hoặc bị bỏ qua. Để các Action này được gửi, hãy sửa quy
tắc trước khi Publish.

Danh sách rỗng ở các trạng thái Release khác hoặc khi mọi Action đều qua các bước kiểm tra này.
Nếu một bản dịch đang chờ hoặc bị lỗi, Release phải đợi bản dịch sẵn sàng mới Publish được.
Danh sách chỉ xét quy tắc Publish. Quy tắc chạy thủ công, theo lịch, nhắc trước giờ phát hành
hoặc qua yêu cầu có chữ ký được xét khi chạy. Trong kết quả lượt chạy, `ruleActionId`
xác định Action đã cấu hình, `id` xác định Action trong lượt chạy đó, còn `status`
và `errorCode` cho biết kết quả và lý do đã ghi nhận.

`PUT …/releases/{releaseId}` sửa một bản nháp, và sửa bản tóm tắt cùng `upgradeGuideUrl` của một
release đang review hoặc đã duyệt ([ADR-0047](adr/0047-editing-an-approved-release.md)); khi
release không còn là nháp, một `version` hoặc `previousReleaseId` khác là
`409 release_status_conflict`, và một release đã publish là `409 release_published`. Khi đã
duyệt, một lần sửa sẽ dịch nhiều hơn bản tóm tắt mới, vì ngữ cảnh Project hoặc một bảng thuật
ngữ đã đổi kể từ lần duyệt, nhận `409 release_edit_retranslates` kèm `characters` và
`languages` cho đến khi được gửi lại với `"retranslationCharacters"` bằng `characters` hiện tại;
trước đó không có gì được lưu. Release trả về người đổi mỗi trường lần gần nhất sau khi duyệt ở
`summaryChange` và `upgradeGuideChange` (`name`, `at`, hoặc `null`). `lastEditedAt` của một note
là lúc một người sửa nó lần gần nhất, `null` với note chưa ai sửa và với note được sửa trước
Flyway `V42` trên một release đã publish; `updatedAt` của note chỉ đổi khi nội dung đã sẵn sàng
của nó đổi, nên không đổi trong lúc ngôn ngữ của nó đang được dịch. Xem
[Sửa một release đã duyệt](release-notes.md#editing-an-approved-release).

Một release note đã publish có các bản sửa đổi
([ADR-0046](adr/0046-correcting-a-published-note.md)). Bản sửa đổi 1 là note như lúc
publish: `origin` là `PUBLISHED`, không có `reason`, cùng tên người publish và thời điểm
publish. Một bản sửa đổi sau đó là một lần sửa, có `origin`, `reason`, `authorName` và
`createdAt` của nó. Ở mọi nơi note được đọc mà không nêu số, tức mục của nó trong `notes`,
bản tải về và nội dung một run automation mới mang theo, bản sửa đổi mới nhất chính là
note, và `revision` của note cho biết đó là bản nào: `1` cho tới khi note được sửa. Note của
một release chưa publish không có bản sửa đổi (`409 release_status_conflict`), và một số mà
note không có là `404 release_note_not_found`. Quản trị viên sửa một note bằng `POST …/revisions`
với `{"corrects", "content", "reason"}`, hoặc dựng lại nó từ
`GET …/correction-preview?origin=RENDERED` rồi lưu `{"origin": "RENDERED", "corrects",
"previewHash", "reason"}`, và bản tải về nhận `?revision={n}`. Để dịch lại note theo ngữ cảnh
Project và bảng thuật ngữ hiện nay, quản trị viên đọc `?origin=TRANSLATED`, lời gọi thêm `characters`
và `translation` (`NONE`, `PENDING`, `FAILED` hoặc `READY`), gửi các đoạn văn còn thiếu bằng
`POST …/notes/{noteId}/translations` với `{"characters": n}` (`202`), rồi lưu
`{"origin": "TRANSLATED", …}`; xem
[Sửa một release note đã publish](release-notes.md#correcting-a-published-note).

`GET …/releases/{releaseId}/term-checks` cho biết một lần
[kiểm tra thuật ngữ](release-notes.md#terms-translated-more-than-one-way) của một release đã duyệt hoặc
đã publish sẽ gửi gì, và bản thân nó không gửi gì. Nó trả về `aiProvider` và `aiModel` (`null` khi
không có nhà cung cấp), `maxInputTokens`, `maxOutputTokens`, và `languages`, mỗi ngôn ngữ dịch một
mục: `ready` (mọi note đã được dịch hay chưa), `textCount`, `estimatedTokens`, `textsByTemplateOnly`,
`textsNotSent`, `notesNotIncluded`, `latest`, lần kiểm tra gần nhất, hoặc `null`, và `result`, lần kiểm tra
thành công mới nhất, hoặc `null`. `result` chính là `latest` khi lần đó thành công, và vẫn là một lần trước
đó khi một lần kiểm tra mới đang chạy hoặc thất bại. Mỗi mục của
`textsNotSent` có `changeId`, `reference`, `title`, `field` và `reason`: `NOT_IN_A_NOTE`,
`NOT_PRINTED`, `NOT_TRANSLATED` hoặc `OTHER_SOURCE_LANGUAGE`; tóm tắt của release không có thay đổi.
`textsByTemplateOnly` đếm các văn bản được gửi vì template của một note in chúng dù không tìm thấy
chúng trong note. Nó phải là `0`, và một lần kiểm tra có số khác sẽ ghi một cảnh báo vào log. `POST` với
`{"language": "vi", "estimatedTokens": n}` yêu cầu một lần kiểm tra và trả `202` với cùng body đó. Khi
lần kiểm tra giờ cần nhiều hơn `estimatedTokens`, phản hồi là `409 term_check_estimate_grown`, kèm ước
lượng hiện tại. Lần kiểm tra vượt giới hạn của bản triển khai nhận `409 term_check_too_large`, kèm
`estimatedTokens` và `maxInputTokens`.

`status` của một lần kiểm tra là `PENDING`, `RUNNING`, `SUCCEEDED` hoặc `FAILED`. Lần thành công có
`terms`, mỗi mục gồm `term` và `forms`, và mỗi cách dịch nêu theo ID các `texts` có nó; `texts` giữ mỗi
cặp văn bản một lần, còn `leftOut` là các thuật ngữ bảng thuật ngữ đã có, mỗi mục kèm `entry`. Lần thất
bại có `failureCode`: `TIMEOUT`, `UNREACHABLE`, `HTTP_STATUS` (kèm `failureHttpStatus`), `REFUSED`,
`INCOMPLETE`, `INVALID`, `TEXTS_CHANGED` hoặc `STALLED`. `inputTokens` và `outputTokens` là số nhà cung
cấp báo, `null` khi họ không báo. `outdated` là `true` khi bản dịch đã thay đổi kể từ đó.

### Automation — [Automation](automation.md) {#automation--automation}

| Phương thức và đường dẫn | Vai trò |
| --- | --- |
| `GET /api/automation/rules`, `POST /api/automation/rules` | quản trị viên |
| `GET`, `PUT`, `DELETE /api/automation/rules/{ruleId}` | quản trị viên |
| `POST /api/automation/rules/{ruleId}/enable`, `POST /api/automation/rules/{ruleId}/disable` | quản trị viên |
| `POST /api/automation/rules/{ruleId}/execute` | quản trị viên |
| `GET`, `POST /api/automation/rules/{ruleId}/corrections` | quản trị viên |
| `POST /api/automation/rules/{ruleId}/webhook-secret/rotate` | quản trị viên |
| `POST /api/automation/rules/cron-preview` | quản trị viên |
| `GET /api/automation/runs`, `GET /api/automation/runs/{runId}` | quản trị viên |
| `POST /api/automation/runs/{runId}/retry`, `POST /api/automation/runs/{runId}/cancel` | quản trị viên |

Một action của lần chạy bị bỏ qua có trạng thái `SKIPPED`, và `errorCode` của nó nói lý do:
`audience_retired` hoặc `nothing_for_audience`. Bỏ qua không phải là lỗi và không có Problem
Details; xem [Lần chạy](automation.md#runs).
Một action của lần chạy không kết nối được tới nơi nhận có trạng thái `FAILED` với
`destination_unreachable`: chưa gửi gì, nên chạy lại nó không cần `confirmUnknown`.
Một bản sửa GitHub Release không ghi gì, và thất bại, khi tag không có release hoặc release là bản
nháp (`github_release_missing`), hoặc khi nội dung của nó không phải thứ lần gửi được sửa đã gửi
(`github_release_edited`); xem [Sửa một GitHub Release](automation.md#correcting-a-github-release).
Một bản sửa Confluence không ghi gì, và thất bại, khi trang không còn hoặc có người đã lưu một
phiên bản không do ReleaseFlow ghi (`confluence_page_edited`), khi đọc trang thất bại
(`correction_read_failed`), hoặc khi lần gửi được sửa không ghi lại liên kết tới trang nào
(`correction_target_unknown`) hay ghi một trang trên site khác với site của action
(`correction_target_other_site`), cả hai trước mọi lời gọi; xem
[Sửa một trang Confluence](automation.md#correcting-a-confluence-page).
Một bản sửa Notion không ghi gì, và thất bại, khi trang không còn, nằm trong thùng rác, đã lưu
trữ, hoặc người sửa nó gần nhất không phải integration (`notion_page_edited`), khi đọc trang thất
bại (`correction_read_failed`), khi nội dung vượt giới hạn của Notion (`notion_content_too_large`,
trước mọi lời gọi), hoặc khi lần gửi được sửa không ghi lại liên kết tới trang nào
(`correction_target_unknown`, trước mọi lời gọi); xem
[Sửa một trang Notion](automation.md#correcting-a-notion-page).
Một action Notion đã thành công có thể có `linkCleanup`: các liên kết do Notion tự thêm vào trang ra
sao. Nó không bao giờ đổi `status` của chính action đó; xem
[Liên kết do Notion tự thêm](automation.md#the-links-notion-adds).
Một action của lần chạy sửa có `kind`: `CORRECTION` khi nó thay thế một lần gửi, được
`correctsRevision` nêu tên, hoặc `FIRST_DELIVERY` khi nó gửi bản sửa đổi mới nhất tới một action
chỉ từng bị bỏ qua; xem [Gửi một bản sửa](automation.md#delivering-a-correction).

### Webhook có chữ ký {#signed-webhooks}

Các endpoint này không cần phiên đăng nhập hay CSRF token; mỗi endpoint tự chứng minh bằng secret
của riêng nó. Mọi thứ khác dưới `/webhooks/` đều bị từ chối.

| Phương thức và đường dẫn | Bằng chứng | Hướng dẫn |
| --- | --- | --- |
| `POST /webhooks/github/{webhookId}` | `X-Hub-Signature-256` | [Nguồn](sources.md#receive-github-webhooks) |
| `POST /webhooks/gitlab/{webhookId}` | Header Standard Webhooks hoặc `X-Gitlab-Token` | [Nguồn](sources.md#receive-gitlab-webhooks) |
| `POST /webhooks/linear/{webhookId}` | `Linear-Signature`, delivery, dấu thời gian và workspace | [Nguồn](sources.md#receive-linear-webhooks) |
| `POST /webhooks/automation/{webhookId}` | `X-ReleaseFlow-Signature-256` | [Automation](automation.md#a-rule-another-system-calls) |
| `GET /webhooks/automation/{webhookId}/runs/{runId}` | `X-ReleaseFlow-Signature-256` | [Automation](automation.md#a-rule-another-system-calls) |

### Changelog công khai {#public-changelog}

Ẩn danh, chỉ `GET`, và không bao giờ được cấp phiên đăng nhập: `/changelog/{slug}`,
`/changelog/{slug}/releases/{entryId}`, `/changelog/{slug}/releases/{entryId}/revisions/{n}` và
`/changelog/{slug}/rss.xml`. Chúng trả về trang và feed, không bao giờ là Problem Details: một địa
chỉ không ai trả lời, và một số không phải bản sửa đổi trước, là `404` không được cache công khai.
Một mục là `public, max-age=300` với `ETag` là `"{entryId}-{revision}-{language}-{build}"`, trong
đó ngôn ngữ là ngôn ngữ giao diện của người đọc còn `{build}` là 12 chữ số thập lục phân đầu của
SHA-256 của phiên bản và commit của bản build, và `304` khi `If-None-Match` khớp; một bản sửa đổi
trước là `public, max-age=86400, immutable` với `X-Robots-Tag: noindex`. Xem
[Changelog công khai](automation.md#public-changelog) và
[Một mục đã sửa](automation.md#a-corrected-entry).

## Mã lỗi theo khu vực {#error-codes-by-area}

| Khu vực | Trạng thái | Mã |
| --- | --- | --- |
| Tài khoản | `400` | `output_language_invalid`, `ui_locale_invalid`, `invitation_invalid`, `organization_slug_invalid` |
| Tài khoản | `404` | `invitation_not_found`, `member_not_found` |
| Tài khoản | `409` | `email_already_registered`, `invitation_already_pending`, `invitation_email_unavailable`, `organization_slug_taken`, `member_last_administrator` |
| Nguồn | `400` | `gitlab_base_url_invalid`, `gitlab_host_not_allowed`, `jira_site_invalid`, `github_token_rejected`, `gitlab_token_rejected`, `linear_token_rejected`, `jira_token_rejected`, `source_credential_required`, `source_signing_token_invalid` |
| Nguồn | `404` | `project_not_found`, `source_not_found` |
| Nguồn | `409` | `github_repository_already_connected`, `gitlab_project_already_connected`, `linear_team_already_connected`, `jira_project_already_connected`, `source_token_missing`, `source_sync_in_progress`, `source_import_not_supported`, `source_import_not_resumable`, `source_disconnected`, `source_not_disconnected`, `source_reconnect_required`, `source_has_no_webhook`, `source_secret_generated`, `source_secret_pasted` |
| Nguồn | `503` | `github_unavailable`, `gitlab_unavailable`, `jira_unavailable` |
| Webhook | `400` | `webhook_payload_malformed` |
| Webhook | `401` | `webhook_signature_invalid` |
| Webhook | `413` | `webhook_payload_too_large` |
| Webhook | `422` | `webhook_repository_mismatch` |
| Thay đổi | `400` | `invalid_change_filter`, `invalid_change_review`, `invalid_sensitive_paths` |
| Thay đổi | `404` | `change_not_found`, `duplicate_candidate_not_found` |
| Thay đổi | `409` | `change_processing`, `change_not_eligible_for_ai`, `duplicate_candidate_decided`, `change_excluded`, `change_in_release` |
| Thay đổi | `502` | `ai_classification_failed` |
| Thay đổi | `503` | `ai_classification_unavailable` |
| Category | `404` | `category_not_found`, `category_suggestion_not_found` |
| Category | `409` | `category_code_taken`, `category_system`, `category_suggestion_decided` |
| Audience | `400` | `template_invalid`, `template_narratives_path`, `template_language_not_targeted`, `invalid_release_languages` |
| Audience | `404` | `audience_not_found` |
| Audience | `409` | `audience_code_taken`, `audience_limit`, `audience_last`, `audience_last_active`, `audience_already_retired`, `audience_not_retired`, `audience_in_use`, `audience_not_preset` |
| Bảng thuật ngữ | `404` | `glossary_term_not_found` |
| Bảng thuật ngữ | `409` | `glossary_term_taken`, `glossary_limit` |
| Release | `400` | `invalid_release_schedule`, `invalid_upgrade_guide_url`, `invalid_previous_release`, `invalid_fold_decision`, `release_note_revision_invalid`, `release_note_correction_origin_invalid`, `term_check_language_invalid` |
| Release | `404` | `release_not_found`, `release_note_not_found`, `folding_suggestion_not_found`, `linked_issue_not_found` |
| Release | `409` | `release_status_conflict`, `release_published`, `release_edit_retranslates`, `release_empty`, `release_review_incomplete`, `change_summary_required`, `release_version_taken`, `classification_changed`, `change_not_releasable`, `change_excluded`, `release_note_render_failed`, `release_notes_missing`, `translations_not_ready`, `linked_issue_status_changed`, `release_note_revision_stale`, `release_note_correction_unchanged`, `release_note_manual`, `audience_retired`, `release_note_preview_changed`, `release_note_render_incomplete`, `release_note_translation_grown`, `release_note_language_not_written`, `release_note_translation_unavailable`, `term_check_running`, `term_check_nothing_to_check`, `term_check_estimate_grown`, `term_check_too_large` |
| Release | `503` | `term_check_unavailable` |

| Automation | `400`, `404`, `409` | Xem [Automation](automation.md#rest) |
