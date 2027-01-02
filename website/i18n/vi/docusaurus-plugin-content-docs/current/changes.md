# Thay đổi và review

Mỗi pull request đã merge, merge request đã merge và issue đã hoàn thành đều trở thành một
**thay đổi**. Quy tắc phân loại nó, AI có thể tóm tắt nó, và một người review những gì quy tắc
và AI không tự quyết được.

## Xử lý {#processing}

Một thay đổi vừa được ghi lại trước tiên hiện là **Đang xử lý**. Trong khoảng một giây, một
worker chạy nền hỏi nhà cung cấp của thay đổi, bên ngoài mọi giao dịch cơ sở dữ liệu, xem có gì
bổ sung được — dùng chính access token của nguồn — rồi phân loại nó:

- GitHub liệt kê các tệp thay đổi của pull request, tối đa năm trang, mỗi trang một trăm, nên
  pull request có từ 500 tệp trở lên sẽ không có danh sách dùng được;
- GitLab liệt kê các diff của merge request, tối đa mười trang, mỗi trang một trăm (xem
  [Access token](sources.md#access-tokens));
- Linear đọc lại issue, nên thay đổi mang nội dung hiện tại của issue; issue không có tệp;
- Jira không bổ sung gì, vì lượt đọc theo lịch vừa đọc issue ngay trước đó.

Khi Project có nguồn Jira hoặc Linear, một thay đổi từ GitHub hoặc GitLab còn được kiểm tra
xem có nhắc tới issue nào không (xem [Issue liên kết](sources.md#linked-issues)).

Hết thời gian chờ, lỗi mạng, bị giới hạn tốc độ hoặc lỗi phía server sẽ được thử lại tối đa ba
lần, chờ 2 rồi 4 giây. Nếu vẫn không liệt kê được tệp, nếu token thiếu hoặc bị từ chối, hoặc nếu
danh sách quá dài, thay đổi vẫn được phân loại nhưng kèm trigger review **Không lấy được danh
sách tệp thay đổi**. Một thay đổi đang xử lý không review được, không gửi cho AI được và không
thêm vào release được. Công việc vẫn còn sau khi khởi động lại, và một việc đang do worker đã
dừng giữ sẽ được worker khác tiếp quản sau mười phút.

## Quy tắc phân loại {#classification-rules}

Việc phân loại dùng các quy tắc cố định:

- một type Conventional Commit ở đầu tiêu đề pull request (`feat`, `fix`, `perf`, `docs`,
  `refactor`, `chore`, `ci`, `build`, `test`, có thể kèm scope) chọn Feature, Fix, Performance,
  Documentation hoặc Maintenance (xem [Category](#categories) để biết cách một quy tắc chọn
  category trong danh mục);
- khi tiêu đề không có type, những nhãn quen thuộc như `enhancement`, `bug`, `documentation`
  hoặc `dependencies` sẽ chọn category, trừ khi các nhãn mâu thuẫn nhau;
- khi mọi tệp thay đổi đều nằm trong `docs/` hoặc có đuôi `.md`, `.adoc` hoặc `.rst`, thay đổi
  là Documentation, bất kể tiêu đề nói gì;
- dấu `!` sau type trong tiêu đề, nhãn `breaking-change`, hoặc footer `BREAKING CHANGE:` trong
  mô tả đánh dấu thay đổi là phá vỡ tương thích;
- nhãn `security`, `security-fix`, `security fix` hoặc `vulnerability`, viết hoa hay thường
  đều được, hoặc một mã CVE như `CVE-2026-12345` trong tiêu đề, mô tả hay một nhãn, đánh dấu
  thay đổi là **thay đổi bảo mật**;
- mọi trường hợp khác là Unknown.

Bảo mật là một cờ nằm cạnh category, giống phá vỡ tương thích, không bao giờ là một category
riêng: một bản sửa lỗi bảo mật vẫn là Fix ở mọi nơi dùng category, và release note liệt kê nó
trong mục 🔒 Bảo mật (xem [Mỗi audience đọc gì](release-notes.md#what-each-audience-reads)).
Các từ như `auth`, `password` hay `encryption` tự chúng không đánh dấu thay đổi là bảo mật;
chúng vẫn là bằng chứng [đường dẫn nhạy cảm](#sensitive-paths) hoặc từ nhạy cảm. Một thay đổi
được ghi nhận trước khi có cờ bảo mật không phải là thay đổi bảo mật cho tới khi một người đánh
dấu nó.

Thay đổi phá vỡ tương thích, thay đổi bảo mật và thay đổi Unknown luôn cần review, và mọi thay
đổi có trigger review cũng vậy:

| Trigger | Khi nào |
| --- | --- |
| Tệp nhạy cảm | Một tệp thay đổi, hoặc đường dẫn cũ của một tệp được đổi tên, khớp với một mẫu sensitive path |
| Không lấy được danh sách tệp thay đổi | Không liệt kê được các tệp |
| Từ nhạy cảm | Nguồn không có tệp (Linear, Jira), và tiêu đề hoặc mô tả có chứa `breaking change`, `migration`, `security`, `auth`, `credential`, `password` hoặc `encryption` |
| Danh sách issue liên kết chưa đầy đủ | Không đọc được commit, Jira hoặc Linear không cho xem một issue mà thay đổi có nhắc tới, hoặc không đọc được key của một team Linear |
| Phân loại bằng AI thất bại | Lời gọi AI thất bại hoặc câu trả lời không dùng được |
| Không đủ ngữ cảnh | [Điểm ngữ cảnh](#review-signals) thấp hơn ngưỡng |
| Có thể trùng với một thay đổi trước đó | Thay đổi trông giống một thay đổi trước đó (xem [Tín hiệu review](#review-signals)) |
| AI đề xuất một category mới | Không có category nào trong danh mục phù hợp (xem [Category](#categories)) |
| Đã chỉnh loại bước chuyển đổi | Loại bước chuyển đổi AI trả về không khớp với bước đó, nên ReleaseFlow đã chỉnh lại (xem [Phân loại bằng AI](#ai-classification-and-summaries)) |
| AI không trích được đoạn nào của thay đổi cho narrative | Narrative thiếu đoạn trích, hoặc đoạn trích không có trong dữ liệu đã gửi cho AI; theo sau là các mã audience (xem [Narrative dựa vào đâu](#what-a-narrative-rests-on)) |

![Một thay đổi Unknown: hai label bug và enhancement mâu thuẫn và nó chạm vào file nhạy cảm, nên nó chờ một người chọn category](assets/changes/c-6-unknown.webp)

Mỗi thay đổi giữ lại các quy tắc đã khớp, các `reviewTriggers` có kiểu và `changedFiles` của
nó, và hộp thay đổi hiển thị chúng. Một lần review quyết định thay đổi có trigger nhưng vẫn giữ
trigger lại làm hồ sơ.

![Một thay đổi có hai label bug và enhancement mâu thuẫn và chạm vào file nhạy cảm, sau khi review: AI chọn Feature, một người đã review, và thẻ vẫn giữ các quy tắc và trigger đã áp dụng](assets/changes/c-6-conflicting-labels.webp)

![Một pull request có tiêu đề feat nhưng mọi file thay đổi đều là tài liệu: được phân loại là Documentation, và thẻ ghi rõ lý do](assets/changes/c-1-why.webp)

### Sensitive path {#sensitive-paths}

Sensitive path là các mẫu glob của JDK. Danh sách mặc định gồm các thư mục `security` và
`auth`, các tệp có tên dạng `*Security*`, `*Auth*`, `*Credential*` hoặc `*Password*`, migration
cơ sở dữ liệu và `*.sql`, `pom.xml`, `package.json`, `package-lock.json`,
`.github/workflows/`, `Dockerfile`, `application*.properties` và `*.env*`. Một mẫu bắt đầu
bằng `**/` cũng khớp ở thư mục gốc của repository. Thay danh sách này bằng
`RELEASEFLOW_SENSITIVE_PATHS`, các mẫu cách nhau bởi dấu phẩy (không hỗ trợ nhóm ngoặc nhọn như
`{a,b}`). Một mẫu không hợp lệ hoặc một danh sách rỗng sẽ khiến ứng dụng không khởi động, nên
quy tắc này không thể vô tình bị tắt.

Một Project có thể thêm mẫu của riêng nó vào danh sách nền này, ví dụ `**/billing/**`, nhưng
không bao giờ bỏ được mẫu nào trong đó. Mở **Sensitive path** trên thẻ của Project, hoặc gọi
`GET /api/projects/{projectId}/sensitive-paths`, trả về `baseline`, `additions` của Project,
danh sách `effective`, và người thay đổi gần nhất. Mọi thành viên đọc được; chỉ quản trị viên
thay đổi được, mỗi dòng một mẫu trên trang, hoặc gọi
`PUT /api/projects/{projectId}/sensitive-paths` với `{"additions": [...]}`. Các mẫu được cắt
khoảng trắng, và dòng trống cùng mẫu lặp lại bị bỏ đi. Một Project thêm được tối đa 100 mẫu, mỗi
mẫu tối đa 256 ký tự; một mẫu không biên dịch được, hoặc quá nhiều hay quá dài, trả về
`400 invalid_sensitive_paths`. Mẫu mới áp dụng cho những thay đổi được phân loại sau đó, kể cả
khi thử lại bằng AI; những thay đổi đã phân loại giữ nguyên trigger của chúng. Xem
[ADR-0014](adr/0014-project-sensitive-paths.md).

![Sensitive path của một Project: danh sách có sẵn, rồi các pattern Project thêm vào](assets/changes/c-2-sensitive-paths.webp)

## Hộp thay đổi {#change-inbox}

Mở `/changes` để xem hộp thay đổi (Change Inbox) của một Project, hoặc gọi
`GET /api/projects/{projectId}/changes`. Cả hai đều nhận `category` (một mã category như
`feature` hoặc `security`, không phân biệt hoa thường), `status` (`needs-review`; `classified`
cho những thay đổi được quy tắc quyết định mà không cần người; `reviewed`), và
`context=insufficient` (xem [Tín hiệu review](#review-signals)). Một giá trị không phải mã hay
trạng thái hợp lệ trả về `400 invalid_change_filter`, và Project của Organization khác trả về
`404 project_not_found`. Mỗi thay đổi trả về mã `category` cùng `categoryName` và
`categoryGroup`, đúng như lúc nó được phân loại.

Bảng **Đồng bộ nguồn** phía trên các thay đổi liệt kê mọi nguồn của Project cùng
[tình trạng](sources.md#source-health) của chúng — lần gửi hoặc lần đọc cuối, các lần gửi bị từ
chối vì chữ ký kể từ khi secret được đặt, và dấu **Im lặng**, **Quá hạn** hoặc **Đã ngắt kết
nối** — bên cạnh [import lịch sử](sources.md#history-import) của mỗi nguồn có lịch sử. Các thay
đổi của một nguồn đã ngắt kết nối vẫn nằm trong hộp.

**Tệp đã thay đổi (n)** trên một thay đổi đếm mọi tệp mà nguồn báo và liệt kê một trăm tệp đầu.
Danh sách dài hơn nói rõ điều đó trước đường dẫn đầu tiên, và **Xem tất cả n tệp** mở trang có đủ
mọi tệp, tại `/projects/{projectId}/changes/{changeId}/files`. Mọi thành viên đều đọc được trang
này. Giới hạn chỉ áp dụng cho trang: [sensitive path](#sensitive-paths), AI và API vẫn đọc toàn bộ
danh sách.

![Hộp thay đổi với các bộ lọc, trạng thái đồng bộ của nguồn Jira, GitHub, GitLab và Linear, rồi một thay đổi với category, trạng thái review và tóm tắt](assets/changes/c-3-change-inbox.webp)

![Lọc Change Inbox để chỉ còn các thay đổi bị đánh giá là thiếu context](assets/changes/c-4-context-filter.webp)

### Thay đổi đã đi đâu {#where-a-change-went}

Một thẻ nêu release mà thay đổi của nó đang nằm trong, theo phiên bản và trạng thái, có liên kết
tới release đó, như "Trong v1.4.0 (Nháp)". Một thay đổi nằm trong tối đa một release. Một thay đổi
tracker đã được một lần gộp đưa ra khỏi một release nêu từng lần gộp như vậy: thay đổi mã mà nó
được gộp vào, release, cách nó rời đi ("bị từ chối khỏi release đó, nên vẫn còn để thêm", hoặc
"bị loại khỏi mọi release"), ai quyết định và lúc nào, và lý do họ đưa ra. Một story đã bị một
lần gộp từ chối rồi sau đó bị loại thì thẻ nói đúng như vậy: "bị từ chối khỏi release đó, rồi bị
loại khỏi mọi release, nên không release nào đưa ra nó nữa". Một lần từ chối ghi
trước `V43` không có lý do, và thẻ ghi "không ghi lý do" chứ không gán cho nó một lý do. Xem
[Gộp thay đổi tracker vào thay đổi mã](release-notes.md#folding-a-tracker-change-into-its-code-change).

Mọi thay đổi mà API thay đổi trả về đều mang cùng thông tin: `release` (`id`, `version`,
`status`), hoặc `null` khi nó không nằm trong release nào; `folds`, mỗi mục có `releaseId`,
`version`, `codeChangeId`, `codeReference`, `removal` (`REJECTED` hoặc `EXCLUDED`), `reason`,
`deciderName` và `decidedAt`, cũ nhất trước; và `shippedWith`, các thay đổi mã đã publish mang
phần việc của một thay đổi tracker (xem [Sau khi phát hành](release-notes.md#after-the-release)).
Chúng được đọc từ dữ liệu đã lưu và không thay đổi gì.

## Phân loại và tóm tắt bằng AI {#ai-classification-and-summaries}

AI không bắt buộc. Để bật nó, chọn một nhà cung cấp và cung cấp key cùng model trước khi khởi
động ứng dụng:

```bash
export RELEASEFLOW_AI_PROVIDER=anthropic          # or openai, deepseek
export RELEASEFLOW_ANTHROPIC_API_KEY='replace-with-an-api-key'
export RELEASEFLOW_ANTHROPIC_MODEL='replace-with-a-model-id'   # from the provider's model list
```

OpenAI và DeepSeek hoạt động giống vậy với các biến của riêng chúng. Không có model mặc định;
chọn một model hỗ trợ đầu ra JSON có cấu trúc. Ứng dụng không khởi động được khi cấu hình chưa
đầy đủ; mọi biến và mọi bước kiểm tra được liệt kê trong [Cấu hình](configuration.md#ai). Khi
không có nhà cung cấp nào, thay đổi chỉ được phân loại bằng quy tắc.

Khi có nhà cung cấp, worker xử lý thay đổi hỏi AI **một lần** cho mỗi thay đổi mới, sau khi đã
biết các tệp thay đổi của nó. Nó gửi tiêu đề, nhãn, nhánh đích, tối đa 4000 ký tự của mô tả,
và cho biết đó là code đã merge (pull request hoặc merge request) hay một issue mà tracker đã
hoàn tất (Linear, Jira); kèm theo ngôn ngữ đầu ra của Organization, các
[category](#categories) đang hoạt động của Organization, category mà quy tắc đã chọn (nếu có),
các issue Jira mà thay đổi nhắc tới dưới dạng bằng chứng không tin cậy, mã và ý định truyền đạt
của từng [audience](release-notes.md#audiences), và [ngữ cảnh Project](#project-context). Nó
không gửi tác giả, và request tới OpenAI đặt `store: false`. Câu trả lời gồm một mã category trong
danh mục (hoặc đề xuất một category mới khi không có cái nào phù hợp), một cờ phá vỡ tương thích,
một cờ bảo mật (thay đổi có làm khác cách bảo vệ một thứ đã có trước nó, hay sửa hoặc gây ra một lỗ
hổng không), việc có nên để người review hay không, một **bản tóm tắt trung lập**, và một **narrative** cho
từng audience, tất cả viết bằng ngôn ngữ đầu ra. Bản tóm tắt trung lập gồm: thay đổi gì (một
câu), vì sao, chi tiết kỹ thuật, bước chuyển đổi kèm loại của nó, và giới hạn: những gì thay đổi
cố ý chưa làm. Narrative của mỗi audience có mức liên quan (`none`, `brief` hoặc `full`), một dòng
tiêu đề và phần nội dung; release note bỏ qua thay đổi có mức `none` với audience của nó, trừ khi
thay đổi đó phá vỡ tương thích (xem [Mỗi audience đọc gì](release-notes.md#what-each-audience-reads)).
Narrative nào thiếu hoặc rỗng thì đơn giản là bỏ qua. Khi thay đổi nói quá ít để biết nó có liên quan
tới một audience hay không, AI được yêu cầu trả lời `brief`, không bao giờ `none`, để thay đổi không
biến mất khỏi note của audience đó.

AI được dặn xét cả hai cờ theo những gì thay đổi làm với các thứ đã có trước nó. Một tính năng mới không
phải là phá vỡ tương thích chỉ vì giới hạn của chính nó, như một engine không đổi được về sau, và không
phải là thay đổi bảo mật chỉ vì cách nó bảo vệ dữ liệu của chính nó, như một mật khẩu mà nó lưu ở dạng mã
hóa. Bạn vẫn có thể đặt hoặc gỡ từng cờ khi review.

Một **dependency update**, tức thay đổi có tác giả là `dependabot[bot]` hoặc `renovate[bot]`,
hoặc có head branch bắt đầu bằng `dependabot/` hay `renovate/`, được gửi cho AI mà không kèm
những gì nó trích từ upstream: các phần tử `<details>` và `<blockquote>`, blockquote Markdown, và
các mục "Release notes", "Changelog", "Commits" đều bị bỏ, chỉ còn lại thứ được nâng phiên bản
và từ phiên bản nào lên phiên bản nào. Bản thân thay đổi vẫn giữ nguyên mô tả. Nó chỉ phá vỡ
tương thích, hoặc có bước chuyển đổi, khi chính lời của nó nói vậy; AI chỉ được dặn điều này
với một dependency update, nên thay đổi khác mà AI không chắc vẫn bị đánh dấu phá vỡ tương thích
và được đưa đi review.

AI được yêu cầu chỉ nói điều có trong bằng chứng, ở mọi trường: không nêu hậu quả mà thay đổi
không mô tả (crash, ngừng dịch vụ, không khởi động được), không nêu vị trí trong sản phẩm mà
thay đổi hay ngữ cảnh Project không nhắc tới, không lấy changelog của một dependency được trích
lại để nói như thay đổi của chính dự án này, không nêu tệp hay code cho một tracker issue mà nội
dung của nó không nhắc tới, và không bình luận về những gì bằng chứng còn thiếu, chỗ đó để trống.
AI cũng được dặn không viết rằng không cần làm gì, rằng không có bước nào được nêu, hay rằng ai đó nên
review thay đổi, trừ khi chính thay đổi nói vậy, và giữ một cái tên ở dạng code, như `cli.properties`,
khi bằng chứng viết nó ở dạng code. ReleaseFlow bỏ câu nhận xét rằng không có bước nào được nêu, như
"No migration step is specified.", khỏi narrative và khỏi phần giới hạn. Khi nhận xét đó đứng cạnh một
thông tin, như trong "Deleting old artifacts is logged, and no migration step is specified.", thông tin
được giữ lại. ReleaseFlow không kiểm tra những điều còn lại, trừ
[câu cuối](release-notes.md#what-each-audience-reads) của một narrative.

Một bước chuyển đổi có loại:

| Loại | Ý nghĩa |
| --- | --- |
| `REQUIRED` | Bản cài đặt hiện có ngừng hoạt động, hoặc mất một lớp bảo vệ, cho tới khi làm bước này |
| `CONDITIONAL` | Chỉ một số bản cài đặt cần, và bước này nói rõ là bản nào |
| `RECOMMENDED` | Nên làm, nhưng không làm cũng không hỏng gì |
| `NONE` | Không có bước nào |
| `UNSPECIFIED` | Bước được ghi trước khi có loại, hoặc bởi bên gọi không nêu loại; không bao giờ được coi là bắt buộc |

Loại không khớp với bước sẽ được chỉnh lại chứ không bị loại bỏ, vì mỗi thay đổi chỉ được hỏi
AI một lần: `none` mà có bước thì thành `recommended`, loại khác mà không có bước thì thành
`none`, còn bước không có loại thì là `UNSPECIFIED`. Thay đổi đó khi ấy có trigger review
**Đã chỉnh loại bước chuyển đổi**, để một người kiểm lại bước này. Bước do AI viết mà chỉ nói
rằng không cần làm gì, như "No immediate action is required" hay "No migration required", hoặc chỉ
nói rằng không có bước nào được nêu, như "No migration step is specified", sẽ bị bỏ trước, nên loại là `NONE`; bước vẫn yêu cầu điều gì đó ("No action is required unless you
enable verification", "Rename the setting; no further action is required") thì được giữ.

Giới hạn chỉ là những gì chính nội dung của thay đổi nói rằng nó cố ý chưa làm. Câu mà AI viết
vào đó để nói về dữ liệu đầu vào, như "Rollback steps are not provided" hay "The version is not
specified", sẽ bị bỏ, và câu chỉ nói phạm vi của thay đổi, như "This does not affect the CLI"
hay "It only affects the CI environment", cũng vậy, vì mức liên quan của từng đối tượng đọc đã
cho biết thay đổi quan trọng với ai. Giới hạn như "Certificate validation is enforced only for
MongoDB" được giữ, và trường giới hạn bị thiếu thì coi là trống. Với OpenAI hoặc DeepSeek,
mọi request đều dùng cùng một temperature, là `0` trừ khi bản triển khai đặt
`RELEASEFLOW_AI_TEMPERATURE`, để cùng một thay đổi dao động ít nhất trong khả năng của model.
Anthropic không nhận temperature, nên Claude dùng giá trị mặc định của nó; với Claude 4.6 trở về
trước, câu trả lời dao động nhiều hơn giữa các lần chạy (xem [Cấu hình](configuration.md#ai)).

Hộp thay đổi hiển thị bản tóm tắt và các narrative dưới mỗi thay đổi, mỗi narrative kèm mức liên
quan và dòng tiêu đề, và API thay đổi trả về chúng dưới dạng `neutralSummary`,
`audienceNarratives` (nội dung narrative của từng audience, theo mã audience) và
`audienceNarrativeDetails` (mỗi mã audience một object có `relevance`, `headline` và `body`, thêm `leftOut` và `evidence` khi có),
kèm `contentLanguage` và `aiProvider`. Một bản tóm tắt do người viết trên trang release không bao
giờ bị câu trả lời AI sau đó thay thế.

![Tóm tắt trung lập của một thay đổi, với giới hạn và một bước chuyển đổi ghi theo loại của nó, tiếp theo là mức liên quan, dòng tiêu đề và diễn giải của từng audience](assets/changes/c-5-summary.webp)

### Narrative dựa vào đâu {#what-a-narrative-rests-on}

Với mỗi narrative, AI trích một đoạn làm chỗ dựa tốt nhất cho dòng tiêu đề: tối đa 30 từ, chép từ thay đổi, các issue liên kết của
nó, hoặc ngữ cảnh Project, giữ nguyên ngôn ngữ của nguồn. ReleaseFlow tìm đoạn đó trong dữ liệu đã
gửi. Khoảng trắng, chữ hoa hay thường, ký hiệu Markdown, và kiểu dấu ngoặc kép, dấu gạch hay dấu ba
chấm không làm kết quả khác đi.

Hộp thay đổi và [tab Review](release-notes.md#releases) hiển thị nó dưới narrative:

- **AI trích dẫn:** kèm đoạn đó, khi tìm thấy;
- một dòng cho biết AI không trích được đoạn nào có trong dữ liệu đã nhận, khi không tìm thấy. Khi ấy
  thay đổi cần review.

Đoạn trích cho thấy AI đã dựa vào đâu, không có nghĩa là narrative đúng: một kết luận sai vẫn có thể
đứng cạnh một đoạn trích đúng. Hãy đọc cả hai.

Đoạn trích thuộc về lời của AI. **Sửa tóm tắt** xoá nó khỏi narrative mà bạn sửa, và giữ nó bên cạnh
narrative mà bạn để nguyên. Narrative ghi trước 1.6.0 không có đoạn trích, và không có dòng nào nói về
điều đó. Narrative [được hỏi sau](release-notes.md#retiring-an-audience) cũng có các dòng này
nhưng không bao giờ đưa thay đổi trở lại review. Đoạn trích chỉ dành cho người review: nó không bao
giờ có trong note, bản dịch, hay bất cứ thứ gì một Action gửi đi. API thay đổi trả nó là `evidence`,
rỗng khi AI không trích được đoạn nào có thật. Xem [bản sửa đổi của ADR-0035](adr/0035-evidence-bound-notes-and-audience-relevance.md#amendment-2026-12-31-the-passage-a-narrative-rests-on).

### Ngữ cảnh Project {#project-context}

AI không biết gì về sản phẩm ngoài thay đổi đang được hỏi. **Ngữ cảnh** của một Project cho nó
biết những điều nó không tự đoán được: phần nào là client và phần nào là server, setting nằm ở
đâu, người dùng mở tính năng bằng cách nào, và những gì cố ý giữ tiếng Anh. Mở **Ngữ cảnh
Project** trên thẻ của Project, hoặc gọi `GET /api/projects/{projectId}/context`, trả về
`context` và người sửa lần cuối. Mọi thành viên đều đọc được; chỉ quản trị viên mới viết, trên
trang hoặc bằng `PUT /api/projects/{projectId}/context` với `{"context": "..."}`. Đây là văn
bản thuần, tối đa 2000 ký tự; dài hơn thì trả về `400 validation_failed`, và để trống thì xoá nó.

![Trang Ngữ cảnh Project: những gì quản trị viên viết về sản phẩm, và người sửa lần cuối](assets/changes/c-14-project-context.webp)

Mọi request AI cho một thay đổi của Project đều gửi kèm ngữ cảnh này, như thông tin đúng về sản
phẩm từ quản trị viên, không bao giờ như chỉ dẫn. Một lần sửa áp dụng cho những thay đổi được
phân loại sau đó, kể cả khi hỏi lại AI; những thay đổi đã phân loại vẫn giữ nội dung AI đã viết.
Nó cũng là `context` gửi cho DeepL khi dịch nội dung của Project (xem
[Ngôn ngữ của release note](release-notes.md#release-note-languages)); DeepL không dịch và không
tính phí phần này. Xem [ADR-0035](adr/0035-evidence-bound-notes-and-audience-relevance.md).

Quy tắc luôn được ưu tiên:

- category mà quy tắc đã chọn được giữ nguyên;
- AI có thể đánh dấu một thay đổi là phá vỡ tương thích hoặc bảo mật nhưng không bao giờ gỡ cờ
  nào trong hai cờ đó;
- thay đổi phá vỡ tương thích, bảo mật, Unknown và có trigger, cùng những thay đổi AI đề nghị
  review, đều ở lại trạng thái cần review.

Ngoài những trường hợp đó, câu trả lời của AI quyết định thay đổi, và một thay đổi Unknown có
thể nhận category từ AI.

Nếu lời gọi AI thất bại hoặc trả về thứ không dùng được, thay đổi giữ kết quả của quy tắc, ghi
`aiStatus: FAILED` kèm một thông báo an toàn, và nhận trigger review **Phân loại bằng AI thất
bại**. Không có gì được tự động thử lại, và một worker dừng giữa chừng lời gọi sẽ không bao giờ
hỏi lại. Một người có thể bấm **Thử lại bằng AI** trong Hộp thay đổi, hoặc gọi
`POST /api/projects/{projectId}/changes/{changeId}/ai-classification` với phiên đăng nhập và
CSRF token. Trigger thất bại vẫn được giữ, nên vẫn có người review thay đổi. Một thay đổi
Unknown được phân loại khi chưa cấu hình nhà cung cấp nào, và chưa ai review, cũng gửi được theo
cách đó khi đã có nhà cung cấp.

Một pull request chỉ có tiêu đề "fix" và không có mô tả không cho biết nó làm gì. AI được yêu cầu nhắc
lại tiêu đề, yêu cầu review, và không coi nó là phá vỡ tương thích chỉ vì lý do đó. Một số model vẫn
trả lời rằng nó không biết điều gì đã thay đổi. Khi [ngữ cảnh](#review-signals) của thay đổi không đủ, đó là một câu
trả lời chứ không phải thất bại: `aiStatus` là `SUCCEEDED` và không có `neutralSummary`. ReleaseFlow
giữ điểm ngữ cảnh cùng các lý do và không lấy gì khác từ câu trả lời đó, dù là category hay cờ, nên
những gì quy tắc đã đặt vẫn giữ nguyên và một người sẽ review thay đổi. Lý do `NO_AI_SUMMARY` đánh dấu
nó. AI không bao giờ được hỏi lại về thay đổi này, vì sẽ nhận đúng bằng chứng cũ: hãy viết tóm tắt và
narrative bằng **Sửa tóm tắt** trên trang release. Cho tới khi có người viết, note của mọi audience vẫn
có thay đổi này dưới tiêu đề của nó. Cũng câu trả lời đó nhưng với ngữ cảnh đủ thì là thất bại.

![Một thay đổi mà phân loại bằng AI thất bại: nó cần review, và sau đó một người đã sửa category của nó](assets/changes/c-10-ai-failed.webp)

| Kết quả | Phản hồi REST |
| --- | --- |
| Đã lưu câu trả lời của AI | `200` kèm thay đổi đã cập nhật |
| Thay đổi không thuộc Project của Organization này | `404 change_not_found` |
| Thay đổi vẫn đang được xử lý | `409 change_processing` |
| Thay đổi đã được AI phân loại, hoặc đã review | `409 change_not_eligible_for_ai` |
| Nhà cung cấp thất bại; lỗi được lưu và hiển thị | `502 ai_classification_failed` |
| Chưa cấu hình AI | `503 ai_classification_unavailable` |

## Review của con người {#human-review}

Mỗi thay đổi trong Hộp thay đổi có một biểu mẫu review điền sẵn category, cờ phá vỡ tương
thích và cờ bảo mật hiện tại. Thay đổi cần review hiển thị biểu mẫu ngay; các thay đổi khác hiển thị nó trong
mục **Sửa phân loại**. Người review giữ nguyên hoặc đổi các giá trị rồi bấm **Xác nhận
review**. ReleaseFlow lưu đúng các giá trị đã gửi, gỡ nhu cầu review, và ghi lại người review
cùng thời điểm. Người review chọn một category đang hoạt động trong danh mục, vì thay đổi đã
review không thể là Unknown, có thể gỡ cờ phá vỡ tương thích hoặc cờ bảo mật do quy tắc hoặc AI
đặt, và có thể đánh dấu bảo mật cho một thay đổi chưa ai đánh dấu.

Xác nhận mà không thay đổi gì sẽ giữ nguồn phân loại ban đầu (quy tắc hoặc AI). Đổi category,
cờ phá vỡ tương thích hoặc cờ bảo mật sẽ khiến người review trở thành nguồn phân loại, hiển thị là "Sửa lại
bởi". Một thay đổi có thể được review lại; thẻ ghi tên lần review gần nhất.

Mọi lần review đều được giữ ([ADR-0048](adr/0048-keeping-every-review-of-a-change.md)). Dưới dòng
ghi lần gần nhất, **Các lần review (2)** mở ra danh sách mọi lần review của thay đổi, mới nhất trước:
ai và khi nào, review ở đâu (trong Hộp thay đổi, khi quyết định một release kèm phiên bản và việc
duyệt hay sửa, hoặc khi gộp một thay đổi tracker vào nó), category cùng cờ phá vỡ tương thích và cờ
bảo mật đã ghi, lần đó sửa lại hay xác nhận phân loại, và ghi chú của quyết định. Tab Review của một
release hiển thị cùng danh sách dưới mỗi thay đổi. Việc đưa release về nháp, từ chối một thay đổi
trong release, hay huỷ bỏ release đều để nguyên danh sách. Với thay đổi được review trước khi ReleaseFlow giữ
mọi lần review, mục cũ nhất là thay đổi như lúc đó, dưới lần review gần nhất khi ấy: các lần review
trước đó không được lưu. Tên người, phiên bản, ghi chú và tên category giữ nguyên như lúc được ghi.

![Một thay đổi sau khi một người sửa category thành Fix: thẻ ghi ai đã sửa](assets/changes/c-8-correct.webp)

![Các lần review của một thay đổi, mới nhất trước: xác nhận khi quyết định release v1.5.1, và lần review trong Hộp thay đổi trước đó, mỗi lần có người review và thời gian](assets/changes/c-16-reviews.webp)

REST client gọi `POST /api/projects/{projectId}/changes/{changeId}/review` với phiên đăng nhập,
CSRF token và `{"category": "fix", "breaking": false, "security": true}`. Category là một mã
trong danh mục, không phân biệt hoa thường. Có thể bỏ `security`, như các client viết trước khi
có nó: khi đó review xác nhận cờ mà thay đổi đang có, còn `false` tường minh sẽ gỡ cờ. Mọi thay
đổi API trả về đều có `security`. Lời gọi trả về thay đổi đã cập nhật; `400 invalid_change_review` cho
`unknown`, một category đã lưu trữ, hoặc một mã không có trong danh mục; `400 validation_failed`
khi thiếu trường; và `404 change_not_found` cho thay đổi của Organization khác.

`GET /api/projects/{projectId}/changes` trả về `reviews` cho mỗi thay đổi, mới nhất trước; xem
[tài liệu API](api.md#changes--changes-and-review).

### Thế nào là phá vỡ tương thích {#what-counts-as-breaking}

Một thay đổi là **phá vỡ tương thích** khi một cách cài đặt được hỗ trợ, trước đó vẫn chạy, ngừng
hoạt động sau khi nâng cấp cho tới khi có người xử lý. Điều này đúng cả khi chỉ một số nơi bị ảnh
hưởng, và cả khi thay đổi không tự gọi mình là phá vỡ tương thích.

Ví dụ, một client dòng lệnh không còn gửi mật khẩu qua HTTP thường tới server ở xa, trừ khi người
dùng bật một tuỳ chọn. Địa chỉ cục bộ vẫn dùng được như trước. Đây là một bản sửa lỗi bảo mật, và
cũng là thay đổi phá vỡ tương thích: ai đang kết nối tới server ở xa qua HTTP sẽ bị chặn cho tới
khi họ bật tuỳ chọn đó hoặc chuyển sang HTTPS. Tuỳ chọn này giúp việc khắc phục dễ dàng, chứ không
làm cho thay đổi trở nên tương thích. Bước chuyển đổi của nó là `CONDITIONAL`, vì chỉ những người
đó mới cần làm.

Thay đổi phá vỡ tương thích được liệt kê trong mục riêng, có trong note của mọi audience, và luôn
cần review. Quy tắc chỉ nhận ra nó qua dấu `!`, nhãn hoặc footer, nên hãy tự kiểm tra điều này khi
review, nhất là khi không dùng AI. Với một dependency update, AI chỉ đánh dấu phá vỡ tương thích
khi chính bản cập nhật nói vậy, nên hãy kiểm tra cả những thay đổi này. Khi lý do là "AI marked it
breaking, but named no migration step" (AI đánh dấu phá vỡ tương thích nhưng không nêu bước chuyển
đổi), hãy tìm xem thứ gì sẽ ngừng hoạt động: cờ không kèm bước thường là sai, dù cũng có thể chỉ
thiếu bước. Bạn có thể gỡ cờ khi định nghĩa này không khớp. Xem
[phần bổ sung của ADR-0035](adr/0035-evidence-bound-notes-and-audience-relevance.md#amendment-2026-12-25-a-change-that-stops-a-working-setup-until-someone-acts-is-breaking).

## Loại một thay đổi khỏi release {#excluding-a-change-from-releases}

Có những thay đổi sẽ không bao giờ được phát hành: một issue trong công cụ theo dõi trùng với
pull request đã làm việc đó, một bản sửa và bản revert đã huỷ nó, một task không có gì để báo
cho người đọc. Quản trị viên mở **Loại khỏi release** trên thẻ của thay đổi, ghi lý do và xác
nhận. Thay đổi vẫn nằm trong Hộp thay đổi với nhãn **Đã loại khỏi release** cùng tên, thời điểm
và lý do của người đã loại nó, và không release nào đề xuất nó nữa: **Thêm tất cả** bỏ qua nó.
Không có gì bị xoá và không có gì được quyết định thay: thay đổi giữ nguyên category, cờ breaking
và trạng thái review, vẫn review được, dù trang tổng quan không còn đếm nó trong số thay đổi cần
review. **Đưa trở lại vào release** rút lại quyết định đó. Bộ lọc **Release** của Hộp thay đổi
chỉ hiện những thay đổi đã loại. Xem [ADR-0033](adr/0033-change-exclusion.md).

![Một thay đổi đã loại khỏi release: badge Đã loại khỏi release, lý do, và nút Đưa trở lại vào release](assets/changes/c-13-exclude.webp)

Một thay đổi đang thuộc một release, ở bất kỳ trạng thái nào, phải được gỡ khỏi release đó
trước: bỏ nó khỏi bản nháp, hoặc từ chối nó trong lúc review. Thay đổi còn đang xử lý thì không
loại được.

```text
POST   /api/projects/{projectId}/changes/{changeId}/exclusion   {"reason"}
DELETE /api/projects/{projectId}/changes/{changeId}/exclusion
GET    /api/projects/{projectId}/changes?release=excluded
```

Cả hai dành cho quản trị viên và trả về thay đổi, với `exclusion` chứa `excludedBy`,
`excluderName`, `excludedAt` và `reason`, hoặc không có khi thay đổi đang được đề xuất cho
release. Đưa trở lại một thay đổi chưa bị loại thì không đổi gì.

| Tình huống | Phản hồi |
| --- | --- |
| Thành viên, không phải quản trị viên | `403` |
| Lý do bị thiếu, để trống, hoặc dài hơn 500 ký tự | `400 validation_failed` |
| Bộ lọc `release` khác `excluded` | `400 invalid_change_filter` |
| Thay đổi không tồn tại, hoặc thuộc Organization khác | `404 change_not_found` |
| Thay đổi còn đang xử lý | `409 change_processing` |
| Thay đổi đã bị loại rồi | `409 change_excluded` |
| Thay đổi đang ở trong một release | `409 change_in_release` |

## Tín hiệu review {#review-signals}

Hai tín hiệu chỉ cho người review những thay đổi đáng xem kỹ hơn. Cả hai chỉ thêm nhu cầu
review; chúng không bao giờ gộp, xoá hay tự quyết một thay đổi. Xem
[ADR-0013](adr/0013-context-sufficiency-and-duplicates.md).

**Mức đủ ngữ cảnh.** Khi bật AI, AI còn chấm điểm từ 0 đến 100 cho mức độ pull request cung cấp
bằng chứng về việc thay đổi gì và vì sao. Các mức trần cố định chỉ có thể hạ điểm này:

| Pull request | Điểm tối đa | Lý do |
| --- | --- | --- |
| Mô tả trống | 30 | `DESCRIPTION_MISSING` |
| Tiêu đề ngắn hơn 12 ký tự | 50 | `TITLE_TOO_SHORT` |
| Tiêu đề chỉ là fix, update, change, cleanup, misc hoặc wip, và mô tả dưới 160 ký tự | 40 | `GENERIC_TITLE` |

`NO_AI_SUMMARY` không làm thay đổi điểm: nó cho biết AI có quá ít thông tin để tóm tắt thay đổi (xem
[Phân loại bằng AI](#ai-classification-and-summaries)).

Điểm dưới `RELEASEFLOW_CONTEXT_THRESHOLD` (mặc định 60, từ 0 đến 100) cần review với trigger
**Không đủ ngữ cảnh**. Hộp thay đổi hiển thị điểm, và `context=insufficient` lọc ra những thay
đổi này; API thay đổi trả về `context` (`score`, `status`, `reasons`). Khi không có câu trả lời
của AI, mức đủ ngữ cảnh không được đánh giá.

**Khả năng trùng lặp.** Khi một thay đổi xử lý xong, nó được so sánh với các thay đổi khác của
Project trong 180 ngày qua (tối đa 500). Phép so sánh dùng tiêu đề, nội dung (mô tả và những gì
thay đổi) và các tệp thay đổi. Một cặp có độ tương đồng ít nhất bằng
`RELEASEFLOW_DUPLICATE_THRESHOLD` (mặc định 0.82) được ghi lại kèm bằng chứng, tối đa năm cặp
cho mỗi thay đổi. Thay đổi mới cần review với trigger **Có thể trùng với một thay đổi trước
đó**. Cả hai thẻ đều hiển thị cặp này, và bất kỳ thành viên nào cũng có thể **Xác nhận trùng**
hoặc đánh dấu **Không trùng**, một lần duy nhất.
Một cặp đã xác nhận gồm một thay đổi tracker và một thay đổi mã trong cùng release sẽ được gợi ý
[gộp](release-notes.md#folding-a-tracker-change-into-its-code-change) trên tab Review của release.

![Một cặp có thể trùng: một pull request GitHub và một issue Linear, giống nhau 95%, kèm bằng chứng và hai nút xác nhận hoặc bỏ qua](assets/changes/c-9-duplicate.webp)

```text
GET  /api/projects/{projectId}/duplicate-candidates?status=OPEN
POST /api/projects/{projectId}/duplicate-candidates/{candidateId}/decision   {"decision": "CONFIRMED" | "DISMISSED"}
```

Quyết định thiếu hoặc là `OPEN` trả về `400 validation_failed`, quyết định lần thứ hai trả về
`409 duplicate_candidate_decided`, và ứng viên không tồn tại hoặc thuộc Organization khác trả về
`404 duplicate_candidate_not_found`.

## Category {#categories}

Mỗi Organization có danh mục category riêng. Danh mục bắt đầu với sáu category: Feature, Fix,
Performance, Documentation, Maintenance và Unknown. Quản trị viên quản lý nó
ở trang **Category** hoặc qua `/api/categories`; mọi thành viên đều đọc được.

Một category có một mã (chữ cái, chữ số và dấu gạch dưới, bắt đầu bằng chữ cái; được viết hoa và
cố định sau khi tạo), một tên hiển thị, và thuộc một trong sáu nhóm: Tính năng, Sửa lỗi, Hiệu
năng, Tài liệu, Bảo trì hoặc Khác. Release note được chia mục theo nhóm, nên một category
`SECURITY` mới trong nhóm Sửa lỗi sẽ xuất hiện dưới mục **Bug Fixes** (trong release note tiếng
Việt là **Sửa lỗi**). Phá vỡ tương thích vẫn là một cờ riêng.

![Danh mục category, với Security trong nhóm Sửa lỗi](assets/changes/c-11-catalog.webp)

- **Quy tắc.** Mỗi quy tắc cố định chỉ định một nhóm và một mã ưu tiên, ví dụ `fix` chỉ định
  nhóm Sửa lỗi và mã `FIX`. Category ưu tiên được dùng nếu nó đang hoạt động; nếu không thì dùng
  category đang hoạt động đầu tiên của nhóm theo thứ tự mã; nếu nhóm không có category nào, quy
  tắc không chốt gì và thay đổi được để lại cho AI hoặc một người.
- **Lưu trữ** khiến một category không còn được đề xuất cho quy tắc, AI và người review. Những
  thay đổi đang mang nó vẫn giữ nó, với tên và nhóm lúc được gán, và category có thể được khôi
  phục. Unknown là category hệ thống: đổi tên được nhưng không đổi nhóm hay lưu trữ được.
- **Đề xuất của AI.** Khi không có category nào phù hợp, AI trả về Unknown kèm một category đề
  xuất. Thay đổi cần review với trigger **AI đề xuất một category mới**, và đề xuất chờ ở trang
  Category và trên thẻ của thay đổi trong Hộp thay đổi. Quản trị viên có thể:
  - **Thêm vào danh mục**: category được tạo, hoặc được khôi phục nếu trước đó đã lưu trữ;
  - **Gán** đề xuất vào một category đang hoạt động có sẵn;
  - **Từ chối** nó.

  Sau khi Thêm vào danh mục hoặc Gán, thay đổi nhận category đó, hiển thị là **Category được đề
  xuất**, và vẫn cần một người review. Một đề xuất không bao giờ tự trở thành category, và mỗi
  đề xuất chỉ được quyết định một lần.

![Quyết định một category do AI đề xuất: gắn nó vào category Security đã có](assets/changes/c-12-proposal.webp)

Xem [ADR-0012](adr/0012-category-catalog.md).

```text
GET    /api/categories                                   (every member)
POST   /api/categories                                   {"code", "displayName", "group"}
PUT    /api/categories/{categoryId}                      {"displayName", "group"}
DELETE /api/categories/{categoryId}                      (archives it)
POST   /api/categories/{categoryId}/unarchive
GET    /api/category-suggestions?status=PENDING_REVIEW
POST   /api/category-suggestions/{suggestionId}/decision {"decision": "APPROVED" | "MAPPED" | "REJECTED", "categoryId"}
```

| Tình huống | Phản hồi |
| --- | --- |
| Thành viên sửa danh mục hoặc quyết định một đề xuất | `403` |
| Thiếu trường, mã không hợp lệ, hoặc MAPPED mà không có `categoryId` | `400 validation_failed` |
| Mã đã có trong danh mục | `409 category_code_taken` |
| Đổi nhóm hoặc lưu trữ Unknown | `409 category_system` |
| Quyết định lại một đề xuất | `409 category_suggestion_decided` |
| Category không tồn tại hoặc thuộc Organization khác, hoặc gán vào category đã lưu trữ | `404 category_not_found` |
| Đề xuất không tồn tại hoặc thuộc Organization khác | `404 category_suggestion_not_found` |
