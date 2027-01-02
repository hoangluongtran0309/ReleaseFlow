# Release note

Một release gom các thay đổi đã review. Khi release được duyệt, ReleaseFlow viết một release
note cho mỗi audience ở mỗi ngôn ngữ release note; khi release được publish, các release note
đó được cố định lại, và quản trị viên chỉ sửa một note bằng cách thêm một bản sửa đổi.

## Audience {#audiences}

Mỗi release đã duyệt có một release note cho mỗi **audience**. Quản trị viên quản lý audience ở
trang **Audience** hoặc qua `/api/audiences`. Mỗi Organization bắt đầu với bốn audience mẫu,
được đặt tên theo ngôn ngữ đầu ra của nó (tiếng Anh hoặc tiếng Việt):

| Mã | Viết cho | Template | Phần cuối |
| --- | --- | --- | --- |
| `operator` | rủi ro vận hành, cách rollback, và cách sản phẩm được triển khai và chạy | dòng tiêu đề kèm liên kết pull request và narrative, rồi vì sao, chi tiết, giới hạn, và bước chuyển đổi dưới nhãn theo loại của nó | liên kết so sánh và hướng dẫn nâng cấp |
| `contributor` | chi tiết triển khai và thay đổi mã nguồn | như operator, nhưng là chi tiết triển khai thay cho chi tiết chung | như operator |
| `end_user` | ngôn ngữ dễ hiểu, những gì người dùng nhận thấy | dòng tiêu đề và narrative, cùng bước chuyển đổi dưới nhãn theo loại của nó khi nó bắt buộc hoặc có điều kiện | không có |
| `support` | những gì khách hàng có thể hỏi, và nên trả lời họ thế nào | dòng tiêu đề kèm liên kết và narrative, bước chuyển đổi dưới nhãn theo loại của nó, và giới hạn | không có |

![Danh sách audience: bốn audience mặc định, audience Database administrators được thêm vào, và audience Support team được thêm vào gắn nhãn Ngừng dùng](assets/release-notes/rn-1-audiences.webp)

Một audience có một **mã** (chữ thường, chữ số và dấu gạch dưới, bắt đầu bằng chữ cái; cố định
sau khi tạo), một **tên hiển thị**, một **ý định truyền đạt** mà AI làm theo khi viết narrative
cho audience đó, một **template** cho mỗi thay đổi, và một [phần cuối](#footer) cho cả note. Ý
định của mỗi audience mẫu kết thúc bằng câu nói khi nào
một thay đổi không liên quan tới audience đó: với người dùng cuối, đó là các thay đổi về build,
CI, dependency, test và nội bộ mà họ không thấy được. Ý định của operator chỉ yêu cầu nêu điều cần
theo dõi sau khi triển khai khi chính thay đổi hoặc [ngữ cảnh Project](changes.md#project-context)
nêu ra. Template là
[Mustache](https://mustache.github.io/mustache.5.html) và dựng một thay đổi thành Markdown với
các biến `whatChanged`, `whyChanged`, `technicalDetail`, `migrationStep`, `migrationKind`,
`limitations`, `narrative`, `headline`, `relevance`, `brief`, `reference`, `pullRequestNumber`,
`pullRequestUrl` và `linkedIssues` — một danh sách mà mỗi phần
tử có `key`, `title`, `type`, `status`, `recordedStatus`, `statusAtReview` và `url`, được escape
như mọi văn bản khác lấy từ công cụ theo dõi issue ([Issue liên kết](sources.md#linked-issues)).
`status` là trạng thái của issue tại thời điểm release được review, hoặc trạng thái đã ghi lại
cùng thay đổi khi không đọc lại được issue; `recordedStatus` là trạng thái đã ghi lại cùng thay
đổi, còn `statusAtReview` là trạng thái đọc được lúc review, để trống khi không đọc được. Một
trạng thái chưa hoàn tất, hoặc ReleaseFlow không biết chắc là đã hoàn tất, để trống ở cả ba trừ
khi có người chọn hiển thị nó (xem [Issue liên kết lúc review](#linked-issues-at-review)), nên
hãy in nó bên trong một section: `{{#status}} ({{status}}){{/status}}`. `migrationKind` là `required`,
`conditional`, `recommended`, hoặc `unspecified` cho bước được ghi trước khi có loại, và để trống
khi không có bước (xem [Phân loại bằng AI](changes.md#ai-classification-and-summaries)). Vì
Mustache không so sánh được giá trị, các section `migrationRequired`, `migrationConditional`,
`migrationRecommended` và `migrationUnspecified` mỗi cái đúng với một loại. `headline` là dòng
tiêu đề một dòng của audience, hoặc `whatChanged` khi không có, nên luôn có giá trị; `relevance` là
`brief` hoặc `full`, và section `brief` đúng với một thay đổi chỉ cần nêu ngắn gọn (xem
[Mỗi audience đọc gì](#what-each-audience-reads)). Các giá trị của bản tóm tắt, `headline` và
`narrative` giữ nguyên Markdown, nhưng mọi HTML thô trong đó đều được escape, nên một
placeholder như `<id>` hiện đúng như đã viết ở mọi nơi note được đọc. `reference` là cách nguồn của thay đổi
gọi tên nó: `#12` cho pull request GitHub,
`!12` cho merge request GitLab, và key của issue, như `APP-12` hay `ENG-12`, cho Jira và Linear;
`pullRequestNumber` là con số trần, bất kể nguồn nào. Một section như
`{{#narrative}} — {{.}}{{/narrative}}` biến mất khi giá trị rỗng. **Xem thử** dựng một thay đổi
mẫu. Template được kiểm tra khi lưu: nó phải biên dịch được, chỉ dùng các biến trên, và dùng
`{{narrative}}` thay vì gọi tên một audience khác.

Các template đi kèm mở đầu bằng `**{{headline}}**`, và các template chi tiết liên kết một thay
đổi bằng `[{{reference}}]({{pullRequestUrl}})`. Template của operator, contributor và support in
giới hạn của một thay đổi trên một dòng riêng, **Giới hạn** (**Limitations**), để những gì thay đổi
chưa làm không bị lẫn vào phần chi tiết; template của người dùng cuối không in chúng. Chúng ghi nhãn bước chuyển đổi theo loại của nó:
**Bước bắt buộc**, **Nếu áp dụng cho bạn**, **Bước khuyến nghị**, hoặc nhãn trung tính **Cách
chuyển đổi** cho bước không ghi rõ loại, nên một bước không ai gọi là bắt buộc sẽ không bao giờ
được trình bày như vậy. Các dòng chi tiết (lý do, chi tiết, và giới hạn) nằm trong `{{^brief}}`, nên
một thay đổi ngắn gọn vẫn giữ dòng tiêu đề, narrative, và bước chuyển đổi, vốn luôn được in dù mức
liên quan là gì. Template của người dùng cuối in bước bắt buộc và bước có điều kiện, và bỏ qua bước
khuyến nghị hoặc bước không ghi rõ loại.
Một audience mẫu có template đã được ai đó sửa, hoặc còn dùng template của 1.0.x, giữ template đó
cho tới khi được đặt lại về preset (xem
[Nâng cấp template của audience tự tạo](#upgrading-custom-audience-templates)), và một Organization
tạo trước khi có preset `support` có thể thêm audience mã `support` rồi đặt lại nó về preset.

Một audience mới bắt đầu với template gồm dòng tiêu đề, narrative, và bước chuyển đổi thuộc bất kỳ
loại nào, có nhãn theo ngôn ngữ đầu ra của Organization. Hãy giữ các dòng in bước chuyển đổi nằm
ngoài `{{^brief}}`, nếu không một thay đổi ngắn gọn với audience đó sẽ mất bước của nó. Một ngôn ngữ
thêm sau này bắt đầu bằng bản sao template chính của audience, nên hãy dịch các nhãn trong mục
**Template theo ngôn ngữ**.

### Mỗi audience đọc gì {#what-each-audience-reads}

Với từng audience, AI cho biết thay đổi liên quan tới audience đó tới mức nào. AI được dặn quyết định
theo thứ tự: `none`, khi ý định truyền đạt của audience nói rằng loại thay đổi này là none, hoặc người đọc này sẽ
không nhận ra và cũng không cần nó; `full`, khi người đọc phải làm gì đó, hoặc cần chi tiết mà dòng
tiêu đề không chứa hết; và `brief` trong mọi trường hợp còn lại. AI cũng viết một **dòng tiêu đề**, một dòng tối đa 20 từ, bên cạnh narrative. Dòng tiêu đề dài hơn, kéo
qua nhiều dòng, hoặc nhận xét về bằng chứng còn thiếu sẽ bị bỏ, và mọi câu trong narrative nhận
xét như vậy ("not provided", "not specified") cũng bị bỏ. Nhận xét rằng không có bước nào được nêu
("no migration step is specified") cũng bị bỏ, và phần còn lại của câu được giữ. Mức liên quan không
xác định được coi là `full`.

Câu cuối của một narrative mà chỉ nói rằng không cần làm gì, như "No operational changes are
required." hay "No action is required unless you want to use this feature in your scripts.", bị
bỏ khỏi narrative. Chỉ câu cuối được xét, không bao giờ là câu duy nhất của narrative, và chỉ khi
nó không nói gì thêm: một lý do, một điều kiện, một chữ "but", hoặc "manual", "immediate" hay "at
this stage" giữ nó lại, câu nói về điều đã thay đổi như "No product behavior has changed." cũng
vậy. Không có gì bị bỏ khỏi một thay đổi phá vỡ tương thích hay có bước chuyển đổi, khỏi dòng
tiêu đề, hay khỏi bất cứ điều gì do người viết. Trang thay đổi hiện câu đó dưới narrative của
nó, sau **Đã bỏ khỏi note:**, và API thay đổi trả nó là `leftOut`; câu đó không bao giờ tới một
note, một bản dịch, hay AI. Muốn giữ nó, hãy viết lại bằng **Sửa tóm tắt**, thao tác này xoá
`leftOut`. Narrative viết trước 1.5.0 không bị lọc. Xem
[bản sửa đổi của ADR-0035](adr/0035-evidence-bound-notes-and-audience-relevance.md#amendment-2026-12-23-a-narratives-closing-sentence-that-only-says-nothing-needs-doing).

Release note bỏ qua một thay đổi có mức `none` với audience của nó, trừ khi thay đổi đó phá vỡ
tương thích: thay đổi phá vỡ tương thích có mặt trong mọi note, và `none` trên nó được coi là
`brief`. Thay đổi không có narrative cho audience (không có AI, AI lỗi, hoặc audience được thêm
sau) được đưa vào đầy đủ.

Một **thay đổi bảo mật** được liệt kê trong mục **🔒 Bảo mật**, ngay sau các thay đổi phá vỡ
tương thích, bất kể category của nó: một bản sửa lỗi bảo mật vẫn là Fix ở mọi nơi khác. Thay đổi
vừa phá vỡ tương thích vừa bảo mật chỉ được liệt kê một lần, trong mục phá vỡ tương thích, và mở
đầu bằng **🔒 Bảo mật:** bất kể template của audience in gì. Thay đổi bảo mật có mặt trong note
của operator, contributor và support kể cả khi nó là `none` với họ, và khi đó được coi là `brief`;
với người dùng cuối hoặc một audience tự tạo, nó theo mức liên quan như mọi thay đổi khác, trừ khi
nó cũng phá vỡ tương thích. Xem
[ADR-0037](adr/0037-security-changes-and-release-note-structure.md).

![Một note operator: cảnh báo thay đổi phá vỡ liên kết tới hướng dẫn nâng cấp, rồi thay đổi phá vỡ đó và mục 🔒 Bảo mật](assets/release-notes/rn-12-operator-note.webp)

Các con số và cảnh báo phá vỡ tương thích mô tả đúng những gì note hiển thị, và mỗi thay đổi chỉ
được đếm một lần, trong mục mà nó được liệt kê. Audience không liên quan tới bất cứ thay đổi nào trong release vẫn có note của mình: tiêu đề,
tóm tắt release, và một dòng nói rằng release này không có gì liên quan tới họ. Việc duyệt vẫn viết
một note cho mỗi audience và ngôn ngữ, và việc publish vẫn cần mọi note. Một hành động automation
không giao note như vậy: nó được [bỏ qua](automation.md#runs) với `nothing_for_audience`, trừ khi
một người đã sửa note, khi đó note được gửi đúng như đã viết.
Xem [ADR-0035](adr/0035-evidence-bound-notes-and-audience-relevance.md).

![Bản xem thử note của một release cho audience Database administrators, không có gì trong release liên quan tới audience này: tiêu đề, tóm tắt release, và một dòng nói như vậy](assets/release-notes/rn-22-nothing-for-audience.webp)

![Template và phần cuối của một audience trong trình sửa, cùng bản xem trước: một thay đổi mẫu rồi tới phần cuối](assets/release-notes/rn-2-template.webp)

### Phần cuối {#footer}

**Phần cuối** (footer) của một audience là một template Mustache được dựng một lần, sau mục cuối
cùng của note (hoặc sau dòng nói rằng release không có gì liên quan tới audience), từ chính các
giá trị của release chứ không phải của một thay đổi:

| Biến | Giá trị |
| --- | --- |
| `version` | phiên bản của release |
| `previousVersion` | phiên bản của [release trước](#releases), hoặc rỗng |
| `compareUrl` | trang so sánh phiên bản trước với phiên bản này trên code host, hoặc rỗng |
| `upgradeGuideUrl` | hướng dẫn nâng cấp của release, hoặc rỗng |
| `releaseUrl` | trang của phiên bản này trên code host, hoặc rỗng |

Giá trị rỗng được coi là false, nên một dòng nằm trong `{{#compareUrl}}…{{/compareUrl}}` biến mất
khi release không có trang so sánh, và `{{^previousVersion}}…{{/previousVersion}}` chỉ hiện với
release đầu tiên. Bên trong một section, `{{.}}` là giá trị của chính section đó và mọi biến khác
của phần cuối vẫn giữ giá trị của nó. Phần cuối chỉ dùng năm biến này; các biến của một thay đổi,
như `whatChanged`, không có trong nó, và các biến của phần cuối không có trong template của thay
đổi. Phần cuối để trống không thêm gì. Phần cuối được kiểm tra khi lưu, như template, và **Xem
thử** dựng thay đổi mẫu rồi tới phần cuối mẫu.

`compareUrl` và `releaseUrl` lấy từ code host duy nhất của Project, theo toạ độ đã dùng khi kết
nối nó; ReleaseFlow không bao giờ hỏi nhà cung cấp, nên việc dựng phần cuối không bao giờ gọi ra
mạng, và một liên kết có thể nhắc tới một tag chưa tồn tại.

| Nguồn | `compareUrl` | `releaseUrl` |
| --- | --- | --- |
| GitHub | `https://github.com/{owner}/{repository}/compare/{previousVersion}...{version}` | `https://github.com/{owner}/{repository}/releases/tag/{version}` |
| GitLab | `{địa chỉ GitLab}/{đường dẫn project}/-/compare/{previousVersion}...{version}` | `{địa chỉ GitLab}/{đường dẫn project}/-/releases/{version}` |

Project không có nguồn GitHub hay GitLab nào, hoặc có nhiều hơn một, sẽ không có liên kết nào;
nguồn Linear và Jira không được tính. `compareUrl` rỗng khi không có release trước. Phiên bản của
mỗi release được dùng đúng như đã viết làm tên tag: ReleaseFlow không thêm hay bỏ chữ `v`, và
không có thiết lập tiền tố tag. Khi tag của một Project không trùng với phiên bản của nó (tag
`v1.2.0` cho phiên bản `1.2.0`, hay tiền tố `server/`), hãy tự viết liên kết trong phần cuối thay
vì dùng hai biến này.

Phần cuối của operator và contributor có hai dòng, mỗi dòng chỉ hiện khi có liên kết của nó:
**So sánh** (`Compare`) liên kết `previousVersion...version` tới trang so sánh, và **Hướng dẫn
nâng cấp** (`Upgrade guide`) liên kết **Đọc trước khi nâng cấp** tới hướng dẫn. Không dòng nào
liên kết `releaseUrl`: một note đã publish thường chính là trang GitHub release, nơi một liên kết
cài đặt sẽ trỏ về đúng trang đang mở. Một note giữ phần cuối mà nó được duyệt cùng, như template
của nó.

![Phần cuối của cùng note operator đó: liên kết tới hướng dẫn nâng cấp](assets/release-notes/rn-12-operator-note-footer.webp)

### Nâng cấp template của audience tự tạo {#upgrading-custom-audience-templates}

1.6.0 in bước chuyển đổi dù mức liên quan là gì. Việc nâng cấp chỉ thay template của một audience mẫu
khi nó đúng y nguyên template đi kèm từ 1.1.0 đến 1.5.1, xét riêng từng ngôn ngữ (xem
[Nâng cấp lên 1.6.0](operations.md#upgrading-to-160)). Mọi template khác giữ nguyên, và ở đó một thay
đổi ngắn gọn vẫn có thể mất bước của nó:

- **Audience tự tạo**, như audience cho DBA, kể cả khi nó bắt đầu từ bản sao của một audience mẫu.
  Audience được thêm trên trang Audience trước 1.6.0 và để nguyên như lúc bắt đầu thì không in bước
  nào cả.
- **Audience mẫu bạn đã sửa.** Các template theo ngôn ngữ chưa ai sửa của nó vẫn được thay.
- **Audience mẫu từ 1.0.x.** Template của nó không có dòng tiêu đề và không phân loại bước.
  Template của `operator` và `contributor` in mọi bước, còn template của `end_user` không in bước
  nào. **Đặt lại về preset** là cách đơn giản nhất để cập nhật. Việc đặt lại cũng khôi phục tên, ý
  định, phần cuối, và template của mọi ngôn ngữ.

Để in bước chuyển đổi trong các audience này, hãy đặt các dòng sau một lần trong template của
thay đổi, bên ngoài `{{^brief}}` … `{{/brief}}`. Nếu chúng đang ở bên trong, hãy chuyển chúng lên
ngay trước `{{^brief}}` đó; với một template chép từ audience mẫu, thay đổi có mức liên quan
`full` vẫn hiện y như trước. Hãy làm vậy ở template chính và ở từng template theo ngôn ngữ:

```text
{{#migrationRequired}}
  - Bước bắt buộc: {{migrationStep}}
{{/migrationRequired}}
{{#migrationConditional}}
  - Nếu áp dụng cho bạn: {{migrationStep}}
{{/migrationConditional}}
{{#migrationRecommended}}
  - Bước khuyến nghị: {{migrationStep}}
{{/migrationRecommended}}
{{#migrationUnspecified}}
  - Cách chuyển đổi: {{migrationStep}}
{{/migrationUnspecified}}
```

Với người đọc chỉ nên thấy những bước không thể bỏ qua, như audience mẫu người dùng cuối, hãy giữ hai
bước đầu. Một note đã được duyệt hoặc publish giữ template mà nó được viết cùng.

Audience tạo trước 1.1.0 giữ nguyên template của mình, kể cả phần giới hạn và phần cuối. Audience mẫu
operator và contributor được nhận phần cuối mới ở mọi ngôn ngữ của chúng, vì trước đó chưa có, còn
audience người dùng cuối và support giữ phần cuối trống. Một audience tự tạo, như audience cho DBA,
bắt đầu với phần cuối trống. Để thêm dòng giới hạn và phần cuối cho nó, thêm dòng này vào template
của thay đổi, ở chỗ các dòng chi tiết khác (trong `{{^brief}}` nếu template có):

```text
{{#limitations}}
  - Giới hạn: {{.}}
{{/limitations}}
```

rồi viết phần cuối của nó, trên trang Audience hoặc qua `footerTemplateBody`:

```text
{{#compareUrl}}
**So sánh:** [{{previousVersion}}...{{version}}]({{compareUrl}})
{{/compareUrl}}

{{#upgradeGuideUrl}}
**Hướng dẫn nâng cấp:** [Đọc trước khi nâng cấp]({{upgradeGuideUrl}})
{{/upgradeGuideUrl}}
```

Với template tiếng Anh, nhãn của các bước là `Required step`, `If it applies to you`, `Recommended
step` và `Migration`, còn các nhãn khác là `Limitations`, `Compare`, `Upgrade guide` và `Read before
upgrading`. Một ngôn ngữ release note khác ngôn ngữ chính có template và phần cuối riêng trong mục
**Template theo ngôn ngữ**. **Đặt lại về preset** trả cho audience mẫu phần cuối đi kèm ở mọi ngôn
ngữ.

Từ 1.2.0, `{{status}}` của một issue liên kết là trạng thái của nó tại thời điểm release được
review, và để trống với issue còn chưa hoàn tất trừ khi có người chọn hiển thị nó. Template in
`({{status}})` trần khi đó sẽ in ra `()`. Hãy bọc nó trong một section để trạng thái trống không
in ra gì. Dòng của một audience DBA, trước:

```text
  - Theo dõi tại [{{key}}]({{url}}): {{title}} ({{status}})
```

và sau:

```text
  - Theo dõi tại [{{key}}]({{url}}): {{title}}{{#status}} ({{status}}){{/status}}
```

Làm tương tự trong template của từng ngôn ngữ (`Tracked in` trong tiếng Anh). Các audience đi
kèm không in issue liên kết nào, nên không audience nào trong số đó thay đổi.

Một Organization giữ từ 1 đến 20 audience. Audience không xoá được khi còn thứ gì đó nhắc tới
nó: một release note, một hành động của quy tắc automation, hoặc lịch sử chạy automation. Quy
tắc đang bật hay đã tắt có thể được đổi sang audience khác trước. Quy tắc đã lưu trữ thì không
sửa được, và lịch sử chạy giữ audience mà nó đã giao tới, nên cả hai giữ audience đó mãi mãi;
lời từ chối nói rõ thứ nào đang giữ nó. Một audience mẫu có thể được đặt lại về phiên bản đi
kèm, theo ngôn ngữ đầu ra hiện tại, và một audience nhóm của bạn thêm với mã của một audience đi
kèm (`operator`, `contributor`, `end_user` hoặc `support`) cũng vậy, và từ đó trở thành audience
mẫu. Xem [ADR-0011](adr/0011-audience-release-notes.md).

### Ngừng dùng một audience {#retiring-an-audience}

Một audience không còn ai viết cho có thể được **ngừng dùng** thay vì xoá, kể cả khi release
note, quy tắc hay lần chạy vẫn còn nhắc tới nó. Mở audience đó trên trang **Audience** và chọn
**Ngừng dùng audience**; danh sách sau đó đánh dấu nó **Ngừng dùng** và cho biết ai đã ngừng dùng
nó và lúc nào. Từ lần duyệt tới, một audience đã ngừng dùng không có release note, AI không được
hỏi narrative của nó, và không có gì được dịch cho nó. Mọi thứ nó đã có vẫn giữ nguyên: template,
phần cuối, các narrative mà thay đổi của nó mang, và mọi release note đã viết cho nó, vẫn mở và
tải về được. Một release đã duyệt trước khi ngừng dùng giữ release note của audience đó cho tới
khi được duyệt lại. Phần xác nhận ngừng dùng liệt kê các quy tắc automation đang bật gửi tới
audience đó: Action của chúng cho audience này được [bỏ qua](automation.md#runs) thay vì thất
bại, và việc bật một quy tắc gửi tới audience đã ngừng dùng bị từ chối.

![Thẻ Quản lý audience với mục Ngừng dùng audience đang mở: tác dụng của việc ngừng dùng, quy tắc đang bật gửi tới nó, và nút Ngừng dùng audience này](assets/release-notes/rn-17-retire-audience.webp)

![Thẻ của một audience đã ngừng dùng: ai ngừng dùng và khi nào, rằng nó không có release note, narrative hay bản dịch, cùng nút Dùng lại](assets/release-notes/rn-18-retired-audience.webp)

**Dùng lại** làm audience hoạt động trở lại, và trang cho biết ai đã dùng lại nó và lúc nào. Một
thay đổi mà AI phân loại trong lúc audience đang ngừng dùng không có narrative cho nó; release
note của audience đó vẫn có thay đổi này dưới dòng tiêu đề trung lập (`whatChanged`), không có
narrative, và không bao giờ bỏ nó đi. Tab **Review** của release liệt kê các thay đổi đó dưới
**Thay đổi không có narrative cho một audience**, để một người viết narrative bằng
**Sửa tóm tắt**, hoặc chỉ hỏi AI các narrative còn thiếu. Nút này cho thấy kích thước ước chừng
của request theo token, tính từ chính nội dung của nó mà không gửi gì; câu trả lời chỉ thêm các
narrative đó và không thay đổi gì khác của thay đổi. Qua API, một release đang review hoặc đã
duyệt liệt kê chúng trong `missingNarratives` (`changeId`, `reference`, `title`,
`audienceNames`, `estimatedTokens`), và bất kỳ thành viên nào cũng hỏi AI bằng
`POST /api/projects/{projectId}/changes/{changeId}/missing-narratives`, trả về thay đổi đó. Một
thay đổi mà AI chưa phân loại, hoặc có quá ít thông tin để tóm tắt (xem
[Phân loại bằng AI](changes.md#ai-classification-and-summaries)), bị từ chối với
`409 change_not_eligible_for_ai`, và loại thứ hai không bao giờ được liệt kê: một người viết narrative
của nó; khi không có AI,
câu trả lời là `503 ai_classification_unavailable`, và một request thất bại là
`502 ai_classification_failed`, không ghi lại gì.

![Các thay đổi chưa có narrative cho một audience, mỗi thay đổi ghi audience còn thiếu và nút Hỏi AI kèm số token ước tính](assets/release-notes/rn-19-missing-narratives.webp)

![Bản xem thử note của audience vừa dùng lại khi chưa có narrative: mỗi thay đổi hiện bằng tóm tắt trung lập, in đậm](assets/release-notes/rn-21-restored-note.webp)

Một Organization luôn giữ ít nhất một audience đang dùng: ngừng dùng audience cuối cùng bị từ
chối, và xoá audience đang dùng cuối cùng cũng vậy. Mỗi lần ngừng dùng và dùng lại được ghi lại
cùng tên của quản trị viên lúc đó. Xem [ADR-0044](adr/0044-retire-an-audience.md).

Mọi endpoint audience chỉ dành cho quản trị viên:

```text
GET    /api/audiences
POST   /api/audiences                          {"code", "displayName", "communicationIntent", "templateBody", "footerTemplateBody"}
GET    /api/audiences/{audienceId}
PUT    /api/audiences/{audienceId}             {"displayName", "communicationIntent", "templateBody", "footerTemplateBody"}
PUT    /api/audiences/{audienceId}/templates/{language}   {"templateBody", "footerTemplateBody"}
DELETE /api/audiences/{audienceId}
POST   /api/audiences/{audienceId}/retire
POST   /api/audiences/{audienceId}/restore
POST   /api/audiences/{audienceId}/reset-to-preset
POST   /api/audiences/preview                  {"templateBody", "footerTemplateBody"} -> {"markdown", "html"}
```

Một audience trả về `footerTemplateBody` cạnh `templateBody`, và `footerTemplateVariants` cạnh
`templateVariants`, mỗi cái theo khoá ngôn ngữ. Request bỏ `footerTemplateBody` sẽ giữ phần cuối
mà audience hay ngôn ngữ đó đang có, và audience mới khi đó không có phần cuối, nên các client viết
trước khi có phần cuối vẫn chạy được. Một audience cũng trả về `retiredAt` và `retirerName`, cả
hai là `null` khi nó đang được dùng.

| Tình huống | Phản hồi |
| --- | --- |
| Thành viên, không phải quản trị viên | `403` |
| Thiếu trường, hoặc mã không khớp `[a-z][a-z0-9_]*` | `400 validation_failed` |
| Template hoặc phần cuối không biên dịch được hoặc dùng biến không tồn tại | `400 template_invalid` |
| Template gọi tới `narratives.<code>` | `400 template_narratives_path` |
| Mã đã được dùng | `409 audience_code_taken` |
| Organization đã có 20 audience | `409 audience_limit` |
| Xoá audience đang dùng cuối cùng | `409 audience_last` |
| Ngừng dùng audience đang dùng cuối cùng | `409 audience_last_active` |
| Ngừng dùng một audience đã ngừng dùng, hoặc dùng lại một audience chưa ngừng dùng | `409 audience_already_retired`, `409 audience_not_retired` |
| Xoá một audience đã có release note, đang được hành động của một quy tắc automation giao tới (bật, tắt hay đã lưu trữ), hoặc có trong lịch sử chạy | `409 audience_in_use`; `detail` nói rõ lý do nào |
| Đặt lại một audience mà không audience đi kèm nào có mã của nó | `409 audience_not_preset` |
| Template cho một ngôn ngữ không nằm trong các ngôn ngữ release note | `400 template_language_not_targeted` |
| Audience không tồn tại hoặc thuộc Organization khác | `404 audience_not_found` |

## Ngôn ngữ release note {#release-note-languages}

Mặc định mọi release note được viết bằng ngôn ngữ đầu ra của Organization. Quản trị viên có thể
chọn tối đa năm **ngôn ngữ release note** ở đầu trang Audience, hoặc gọi
`PUT /api/organization/release-languages` với `{"targetLanguages": ["en", "vi"]}`; mọi thành
viên đọc được chúng bằng `GET`. Tag được chuẩn hoá và bỏ phần lặp; danh sách rỗng, nhiều hơn năm
ngôn ngữ, hoặc tag không hợp lệ trả về `400 invalid_release_languages`. Khi đó duyệt một
release sẽ viết một release note cho mỗi audience và mỗi ngôn ngữ, nên bốn audience bằng tiếng
Anh và tiếng Việt cho ra tám release note.

Mỗi audience có template riêng cho từng ngôn ngữ release note mà ngôn ngữ đầu ra không bao phủ,
được tạo khi thêm ngôn ngữ hoặc thêm audience: một audience mẫu bắt đầu từ template đi kèm của
nó bằng ngôn ngữ đó, với các nhãn đã dịch, còn mọi audience khác bắt đầu từ bản sao template
chính của nó. Sửa chúng trong mục **Template theo ngôn ngữ** trên trang của audience, hoặc gọi
`PUT /api/audiences/{audienceId}/templates/{language}`. Đặt lại một audience mẫu cũng đặt lại
các template này.

Bản tóm tắt, dòng tiêu đề và narrative của một thay đổi được viết bằng ngôn ngữ mà AI (hoặc người
viết) đã dùng; mức liên quan không phải văn bản nên không bao giờ được dịch. Với một release note bằng ngôn ngữ khác, chúng được dịch bằng
[DeepL](https://developers.deepl.com/docs) sau khi duyệt, không bao giờ trong lúc duyệt:

```sh
export RELEASEFLOW_TRANSLATION_PROVIDER=deepl   # the default is disabled
export RELEASEFLOW_DEEPL_API_KEY=...            # a key ending in :fx uses the free API
# RELEASEFLOW_DEEPL_BASE_URL overrides the host chosen from the key.
```

Các bản dịch được xếp hàng theo từng thay đổi và từng ngôn ngữ, và một worker chạy nền gửi chúng
tới DeepL theo lô. Văn bản đã dịch được cache cho Organization, nên cùng một văn bản không bao
giờ bị gửi hai lần, và một bản tóm tắt không đổi sẽ không bao giờ bị dịch lại, kể cả khi release
quay về nháp rồi được duyệt lại. Bị giới hạn tốc độ, lỗi phía server hoặc lỗi mạng được thử lại
tối đa năm lần với khoảng chờ tăng dần; mọi lỗi khác là lỗi cuối cùng. Tiêu đề pull request dùng
thay cho bản tóm tắt bị thiếu thì không được dịch.

DeepL cũng nhận [ngữ cảnh](changes.md#project-context) của Project làm `context`, phần này giúp
dịch đúng hơn và không bị dịch hay tính phí. Bản dịch được cache theo cả ngữ cảnh: sửa ngữ cảnh
thì lần duyệt tiếp theo sẽ dịch lại, còn khi ngữ cảnh không đổi thì cùng một văn bản vẫn không
bao giờ bị gửi hai lần.

**Tóm tắt** của chính release, dòng nằm dưới tiêu đề của release note, cũng được dịch theo cách
đó. Tóm tắt do người viết, bằng ngôn ngữ đầu ra của Organization, nên release note bằng ngôn
ngữ đó in nguyên văn, còn release note bằng mọi ngôn ngữ khác chờ bản dịch như nội dung của một
thay đổi. Bản dịch không bao giờ thay thứ người đã gõ: release vẫn giữ tóm tắt của nó, chỉ có
release note bằng ngôn ngữ khác đọc văn bản đã dịch. Release không có tóm tắt thì không có gì
để dịch.

Cho tới khi có đủ bản dịch, release note hiển thị văn bản chưa dịch và ở trạng thái **Đang
dịch**; trang release tự cập nhật khi bản dịch về tới. Một release note dịch thất bại, hoặc cần
dịch trong khi nhà cung cấp dịch đang tắt, ở trạng thái **Chưa dịch**. **Chạy lại bản dịch** sẽ
chạy lại những bản dịch thất bại, và sửa tay một release note như vậy sẽ khiến nó sẵn sàng.
Release chỉ được publish khi mọi release note đều sẵn sàng: nếu không, publish trả về
`409 translations_not_ready`, và cơ sở dữ liệu cũng từ chối. Sửa một bản tóm tắt sau khi duyệt
sẽ dịch văn bản mới. Xem [ADR-0015](adr/0015-multilingual-release-notes.md).

![Vài giây sau khi duyệt v1.6.0: sáu note tiếng Việt đang được dịch, Contributor · vi hiện Đang dịch và vẫn là tóm tắt tiếng Anh, phần thông tin release hiện tóm tắt và không có hướng dẫn nâng cấp](assets/release-notes/rn-3-translating.webp)

![Note Contributor tiếng Việt của v1.2.0 khi bản dịch đã về: tóm tắt release và mọi thay đổi đều bằng tiếng Việt, và bảng thuật ngữ Đã gửi kèm mọi bản dịch](assets/release-notes/rn-4-translated.webp)

```text
GET  /api/organization/release-languages
PUT  /api/organization/release-languages                               {"targetLanguages"}
POST /api/projects/{projectId}/releases/{releaseId}/translations/retry
```

### Bảng thuật ngữ {#glossary}

Dịch máy biến thuật ngữ sản phẩm thành những từ mang nghĩa khác: khi không có gì hỗ trợ, DeepL
dịch "console" của dbvault thành *giao diện dòng lệnh*, "image" thành *hình ảnh*, và "pull
request" thành *yêu cầu kéo*. **Bảng thuật ngữ** của Organization, trên trang **Bảng thuật
ngữ**, sửa điều đó cho mọi note được dịch. Bảng có hai loại mục:

- **thuật ngữ giữ nguyên** luôn ở dạng tiếng Anh trong mọi ngôn ngữ: `CLI`, `console`, `image`,
  `pull request`. DeepL vẫn viết câu quanh nó và có thể đổi dạng cho hợp ngôn ngữ, nên
  "images" của dbvault thành *các image*: thuật ngữ giữ nguyên không phải là chữ đóng băng;
- **bản dịch cố định** luôn dịch thành cùng một cụm từ giữa hai ngôn ngữ, ghi bằng ngôn ngữ
  chính: `en → vi`, "storage" → *lưu trữ*. Mục này được ưu tiên hơn thuật ngữ giữ nguyên có cùng
  chữ, chỉ với hai ngôn ngữ của nó.

Quản trị viên sửa bảng và mọi thành viên đều xem được. Không có gì được tự thêm: trang gợi ý
những thuật ngữ hay gặp trong release note phần mềm, và chỉ những thuật ngữ quản trị viên chọn
mới được giữ. Một thuật ngữ dài 1 đến 100 ký tự trên một dòng, bảng có tối đa 500 mục, và mỗi mục
phải khác nhau chính xác từng ký tự: "Image" và "image" là hai mục. Mục viết thường thường
cũng giữ được từ viết hoa ở đầu câu, nhưng không phải lúc nào cũng vậy: trong các note dùng để
kiểm thử ReleaseFlow, DeepL vẫn dịch "Migration" và "Secrets" ở vị trí đó. Thêm dạng viết hoa thành một mục riêng có cái
giá của nó. Trong các lần kiểm tra của ADR-0036, một từ điển có cả "image" lẫn "Image" giữ được
"Image" nhưng lại dịch chữ "image" viết thường ở phía sau trong cùng câu, chữ mà chỉ riêng mục
"image" đã giữ được. Vì vậy dạng thứ hai có thể đổi từ ở đầu câu lấy chính từ đó ở mọi chỗ khác.
Chỉ thêm nó cho từ mà DeepL vẫn đổi, và đọc lại từ viết thường trong note được dịch lần tới; nếu
giờ nó bị dịch, hãy xoá dạng thứ hai đi.

![Trang Bảng thuật ngữ: các thuật ngữ giữ nguyên trong mọi ngôn ngữ, các bản dịch cố định en → vi, và trạng thái đồng bộ DeepL của cặp ngôn ngữ đó](assets/release-notes/rn-10-glossary.webp)

Bảng thuật ngữ định hướng DeepL chứ không ràng buộc từng chữ. DeepL vẫn có thể dịch một thuật ngữ
giữ nguyên nằm trong một cụm dài hơn: dù đã giữ nguyên "image", "secret" và "container", note của
dbvault vẫn bị dịch "container images", "emulator image" và "repository secrets", và một lần cả
"The console" ở đầu câu. Khi DeepL dịch một thuật ngữ nằm trong một cụm, thêm cả cụm đó thành một
thuật ngữ giữ nguyên riêng (`container images`, `repository secrets`).

Mỗi cặp ngôn ngữ mà Organization dịch là một từ điển trong một glossary của DeepL, với phiên bản
là mã băm của nội dung được gửi. Lúc duyệt chỉ ghi lại rằng cặp đó cần được đồng bộ, và một job
nền đồng bộ nó lên DeepL ngoài mọi transaction, thử lại tối đa năm lần khi gặp giới hạn tần suất,
lỗi máy chủ hoặc lỗi mạng. Bản dịch của cặp đó chờ lần đồng bộ ấy, rồi được gửi kèm bảng thuật
ngữ bên cạnh ngữ cảnh của Project. Phiên bản bảng thuật ngữ là một phần của khoá cache bản dịch,
nên:

- một lần sửa sẽ dịch lại ở lần duyệt tới, kể cả tóm tắt của chính release;
- một lần sửa không làm đổi từ điển, như xoá một thuật ngữ rồi thêm lại, không dịch lại gì;
- một Organization không có bảng thuật ngữ gửi đúng những yêu cầu như trước.

Bảng thuật ngữ không bao giờ giữ một release lại. Cặp mà DeepL không hỗ trợ bảng thuật ngữ, hoặc
đồng bộ thất bại, được dịch mà không có nó, và với mỗi ngôn ngữ, trang release cho biết bảng
thuật ngữ **Đã gửi kèm mọi bản dịch**, vẫn đang chờ, hay **Chưa áp dụng**, và vì sao: cặp không được
hỗ trợ, đồng bộ thất bại, hoặc DeepL trả lời bằng ngôn ngữ nguồn khi dùng bảng thuật ngữ. **Đã gửi
kèm mọi bản dịch** nghĩa là bảng thuật ngữ đã được gửi cùng mọi bản dịch sang ngôn ngữ đó, không
phải DeepL đã giữ đúng mọi thuật ngữ; đọc lại note, và thêm cụm mà DeepL đã dịch thành một thuật
ngữ giữ nguyên riêng. Bảng thuật ngữ không bao giờ được gửi cho AI.

Khi DeepL trả lời một số đoạn bằng ngôn ngữ nguồn, trang cho biết bảng thuật ngữ đã được áp dụng
cho bao nhiêu phần của ngôn ngữ đó, như "Đã áp dụng cho 16 trên 17 đoạn văn bản", kèm số đoạn được
dịch không dùng nó và vì sao. Một đoạn văn bản ở đây là một trường mà một bản dịch chứa, như tóm
tắt của một thay đổi, một narrative hay bản tóm tắt release, nên một đoạn mà hai thay đổi cùng có
được tính một lần trong mỗi thay đổi; đây không phải số ký tự mà một lần sửa hay chạy lại gửi đi,
vốn tính mỗi đoạn khác nhau một lần cho mỗi ngôn ngữ. Trang không đề nghị chạy lại vì lý do đó:
chạy lại sẽ gửi các đoạn đó kèm bảng thuật ngữ thêm lần nữa, và thường kết quả vẫn như cũ, nên hãy
sửa note nếu một thuật ngữ quan trọng. Khi đồng bộ thất bại, một release đã duyệt đề nghị **Chạy lại
bản dịch**, trước hết cho biết số ký tự sẽ gửi, được đếm mà không gửi gì, và thử đồng bộ lại. Một
release được duyệt trước thay đổi này không có số đếm và hiển thị như trước.

![Các note của một release đã duyệt: bảng thuật ngữ Đã gửi kèm mọi bản dịch sang vi](assets/release-notes/rn-11-glossary-state.webp)

Bản dịch trả về bằng ngôn ngữ nguồn không được lưu như một bản dịch. Với note tiếng Việt, một câu
còn ít nhất ba từ cần dịch mà không có dấu tiếng Việt nào sẽ bị coi là chưa dịch; với một ngôn ngữ
dùng chữ viết khác, như tiếng Nhật hay tiếng Nga, một câu không có ký tự nào của chữ viết đó cũng
vậy. Thuật ngữ giữ nguyên, mã, URL, đường dẫn và những từ như `MongoDB` không được tính. Câu trả
lời không đạt được dịch lại một lần không có bảng thuật ngữ, và nếu vẫn không đạt thì note ở
trạng thái **Chưa dịch**, như mọi bản dịch thất bại. Các ngôn ngữ chữ Latin khác chưa có bước kiểm
tra này. Xem [ADR-0036](adr/0036-translation-glossary.md).

Khi có bảng thuật ngữ, DeepL đổi chữ hoa chữ thường của một số từ dạng mã: `<backup-id>` trở thành
`<BACKUP-id>`, và `dbvault-cli` thành `dbvault-CLI`. Vì vậy bản dịch giữ nguyên các **placeholder**
của bản gốc (`<`, một chữ cái, rồi chữ cái, chữ số, gạch nối hoặc gạch dưới, rồi `>`) và các **tên
có gạch nối viết thường** đúng như bản gốc viết: chỗ nào bản dịch chỉ khác chúng ở chữ hoa chữ
thường thì được đưa về dạng của bản gốc, và không gì khác thay đổi. **Tên có dấu chấm**, như
`cli.properties` hay `README.md`, cũng được trả lại chữ hoa chữ thường của bản gốc, dù bản gốc viết
thế nào. Một từ mà bản gốc viết theo hai cách được để nguyên như DeepL viết, và một từ thông thường
cũng vậy: "Docker" thay cho "docker" được giữ. Việc này diễn ra khi bản dịch được ghi lại, dù lấy từ
DeepL hay từ cache, và mỗi lần nó được đọc, nên một bản dịch có từ trước được sửa ở lần duyệt tới mà
không gửi yêu cầu nào, và không gì được gửi đi thay đổi. Placeholder mà DeepL làm mất thì để nguyên
là mất và được ghi vào log. Xem [ADR-0040](adr/0040-translation-placeholders.md).

DeepL còn dịch cả chữ bên trong một **code span**: `under 1 s` trở thành `dưới 1 giây`. Code span
báo cho người đọc gõ hoặc tìm đúng chuỗi đó, nên bản dịch cũng giữ các span của bản gốc. Một span
có nội dung mà bản gốc có viết thì được giữ nguyên, kể cả khi bản gốc viết nó không có span: DeepL
thêm span quanh những tên như `--target-id`, nên note đã dịch có thể có những span mà bản gốc không
có. Các span mà DeepL đã dịch được trả lại nội dung của bản gốc, theo thứ tự, khi số của chúng bằng
số span của bản gốc mà bản dịch làm mất. Nếu không thì chúng được để nguyên như DeepL viết và số
lượng được ghi vào log. Văn bản có code block dạng fence hoặc span hai backtick giữ nguyên các span
như đã viết. Nếu DeepL vừa đổi chỗ vừa dịch hai span thì mỗi span nhận nội dung của span kia; đó là
giới hạn đã biết của việc ghép theo thứ tự.

Vì vậy, hãy viết một tên mà người đọc phải tìm đúng như vậy, như một trường, một tham số hay một
chuỗi giao diện in ra bằng tiếng Anh, trong **code span**: `limit`, không phải 'limit'. Chữ trong
dấu nháy được dịch như mọi chữ khác, vì dấu nháy chứa từ thông thường cũng nhiều như chứa tên.

![Note tiếng Việt của một release cho End user: hai code span `no objects checked` và `0 objects checked` giữ nguyên như bản tiếng Anh, trong khi chuỗi đặt trong dấu nháy đơn đã bị dịch; bên cạnh là Markdown của note](assets/release-notes/rn-23-code-span-vi.webp)

```text
GET    /api/glossary
GET    /api/glossary/suggestions
POST   /api/glossary/kept-terms                    {"terms": ["console", "CLI"]}
DELETE /api/glossary/kept-terms/{termId}
POST   /api/glossary/translations                  {"sourceLanguage", "targetLanguage", "sourceTerm", "targetTerm"}
DELETE /api/glossary/translations/{translationId}
```

`POST /api/glossary/kept-terms` thêm tất cả thuật ngữ hoặc không thêm gì. `GET /api/glossary`
trả về `keptTerms`, `translations`, `entryLimit` và `pairs`: với mỗi cặp ngôn ngữ mà Organization
dịch, `entryCount` và `status` là `empty`, `not_synced`, `pending`, `synced`, `outdated` (đã sửa
từ lần đồng bộ trước), `unsupported`, hoặc `failed` kèm `error`.

| Tình huống | Phản hồi |
| --- | --- |
| Thuật ngữ trống, quá dài hoặc nhiều dòng, ngôn ngữ không hợp lệ, hoặc hai ngôn ngữ giống nhau | `400 validation_failed` |
| Thuật ngữ bảng đã có, ở dạng giữ nguyên hoặc cho cặp đó | `409 glossary_term_taken` |
| Quá 500 mục | `409 glossary_limit` |
| Mục không tồn tại hoặc thuộc Organization khác | `404 glossary_term_not_found` |

**DeepL API Free chỉ có một bảng thuật ngữ.** Mỗi Organization dùng một glossary của tài khoản
DeepL, và tài khoản API Free chỉ có số glossary mà gói cho phép, là một khi được thử. Với key
như vậy, Organization đồng bộ đầu tiên được dùng glossary; lần đồng bộ của mọi Organization khác
thất bại ngay với `quota_exceeded` (mã `456` của DeepL, không bao giờ thử lại), trang release của
nó cho biết bảng thuật ngữ chưa được áp dụng, và note của nó được dịch mà không có bảng thuật ngữ.
ReleaseFlow không bao giờ xoá glossary trong DeepL.

### Những từ có thể không phải tiếng Việt {#words-that-may-not-be-vietnamese}

DeepL dịch từng đoạn văn bản riêng lẻ, và thỉnh thoảng để lại một từ bằng ngôn ngữ khác: trong
các note dùng để kiểm thử ReleaseFlow, nó viết từ tiếng Đức "skript" ở chỗ phần còn lại của các
note viết "tập lệnh". Dưới mỗi note tiếng Việt, trang release liệt kê **Những từ có thể không phải
tiếng Việt**: các từ trong câu trả lời của DeepL được viết bằng chữ Latin, không theo chính tả của
một âm tiết tiếng Việt, và không có trong đoạn văn bản đã gửi cho DeepL lẫn trong bảng thuật ngữ.
Một từ được liệt kê vẫn có thể đúng, chẳng hạn từ mượn hoặc tên riêng; danh sách chỉ chỉ ra chỗ
cần đọc.

![Những từ có thể không phải tiếng Việt, dưới một note tiếng Việt: "skript", nhãn, và dòng giải thích DeepL đã viết chúng, một từ được liệt kê vẫn có thể đúng, và không có gì bị thay đổi hay bị chặn](assets/release-notes/rn-33-foreign-words.webp)

Những thứ sau không bao giờ được liệt kê:

- mọi thứ trong một code span, một URL, một đường dẫn, một tên tệp, một cờ (`--target-id`) hoặc
  một định danh (`retention_days`, `cli.properties`);
- một từ có chữ hoa sau chữ cái đầu tiên (`API`, `CLI`, `PRs`, `MongoDB`, `dbVault`); một từ chỉ
  viết hoa chữ cái đầu, như "Skript" ở đầu câu, được kiểm tra như mọi từ khác;
- các chữ cái liền với một chữ số, như `V14` hay `S3`, một phiên bản như `v1.4.0`, và các chữ cái
  đứng một mình;
- một từ mà một từ trong đoạn văn bản nguồn của nó bắt đầu bằng, không phân biệt hoa thường, vì
  tiếng Việt không biến hình: "client" cho "clients", "logic" cho "logical"; một từ kết thúc bằng
  một phụ âm và "y" cũng vậy khi nguồn của nó có dạng "ies", như "proxy" cho "proxies";
- các thuật ngữ của bảng thuật ngữ, giữ nguyên hay có bản dịch cố định.

Một từ được xét ở dạng dựng sẵn và bỏ dấu thanh, nên "hoà" và "hòa", dù được mã hoá thế nào, là
cùng một âm tiết; danh sách hiển thị mỗi từ đúng như DeepL đã viết. Việc kiểm tra ưu tiên im lặng
hơn là báo nhầm: một từ tiếng Anh viết giống một âm tiết tiếng Việt, như "can", sẽ bị bỏ sót chứ
không bị liệt kê.

Danh sách là bằng chứng cho những người review một release, và không gì khác. Không có gì bị thay
đổi, bị chặn, bị thử lại hay được thêm vào bảng thuật ngữ vì nó, và việc duyệt lẫn publish không
bao giờ chờ nó. Nó không gọi DeepL lẫn AI: nó đọc những câu trả lời ReleaseFlow đã có. Nó có trên
trang release, trong bản xem trước của một lần sửa, và trong API dưới tên `foreignWords`, và không
bao giờ có trên changelog công khai, trong feed của changelog đó, hay trong bất cứ thứ gì một Action
gửi đi. Khi một release đã được publish, trang của nó liệt kê các từ của bản sửa đổi mà mỗi note
đang hiển thị, nên một bản sửa đổi do một người viết không hiển thị từ nào.

Chỉ note tiếng Việt được kiểm tra. Một note bằng ngôn ngữ khác, một note do một người sửa, một bản
sửa đổi do một người viết, và một note được viết trước khi có việc kiểm tra này không liệt kê gì,
và `foreignWords` của chúng là `null`. Danh sách được ghi cùng note và cố định cùng note khi
publish, và một bản sửa đổi được dựng lại hay dịch lại giữ danh sách của riêng nó, nên bản xem trước
cho thấy từ đó đã mất chưa trước khi bạn lưu. Để đổi từ đó, hãy sửa note, hoặc cho thuật ngữ nguồn
của nó một bản dịch cố định trong [bảng thuật ngữ](#glossary) cho release sau.

### Thuật ngữ được dịch theo nhiều cách {#terms-translated-more-than-one-way}

DeepL dịch từng văn bản riêng lẻ, nên một thuật ngữ có thể được dịch khác nhau giữa các văn bản:
"client" là "máy khách" trong một narrative và "khách hàng" trong narrative tiếp theo. Khi có cấu hình
nhà cung cấp AI, quản trị viên có thể nhờ AI so các văn bản của một release với bản dịch và liệt kê
những thuật ngữ như vậy. Việc kiểm tra chỉ chạy khi có người yêu cầu, và chỉ là thông tin cho người
duyệt tham khảo: nó không thay đổi hay chặn gì
([ADR-0049](adr/0049-terms-translated-more-than-one-way.md)).

**Yêu cầu kiểm tra.** Trên trang của một release đã duyệt hoặc đã publish, dưới mục **Thuật ngữ được
dịch theo nhiều cách**, mỗi ngôn ngữ dịch cho biết khi hỏi sẽ gửi gì: bao nhiêu văn bản, tới nhà cung
cấp nào và khoảng bao nhiêu token đầu vào. Ước lượng là độ dài của request chia cho bốn; số thật tùy
theo model. Câu trả lời và phần suy luận, nếu có, được tính thêm thành token đầu ra. Mỗi lần hỏi gửi một
request và không bao giờ tự gửi lại. Mỗi ngôn ngữ chỉ có một lần kiểm tra chạy tại một thời điểm, và
trang tự tải lại khi có câu trả lời. Một lần kiểm tra được chạy tối đa năm phút, hoặc theo
[`RELEASEFLOW_AI_TIMEOUT`](configuration.md#ai) nếu giá trị đó dài hơn.

**Những gì được gửi.** Các văn bản mà note của release in ra ở ngôn ngữ đó, mỗi văn bản kèm bản dịch,
và tên hai ngôn ngữ. Không có gì nêu tên tổ chức, dự án hay release, nhưng chính các văn bản là nội
dung note của bạn. Trang nêu tên mọi văn bản không được gửi và lý do:

| Lý do | Ý nghĩa |
| --- | --- |
| Chưa có bản dịch đã lưu | Một note hiện bản gốc của văn bản, vì nó chưa được dịch |
| Viết bằng ngôn ngữ khác | Tổ chức đã đổi ngôn ngữ đầu ra nên release có văn bản ở hai ngôn ngữ; lần kiểm tra so các văn bản ở ngôn ngữ mà phần lớn thay đổi được viết |
| Không note nào được so sánh in nội dung này | Bình thường: chẳng hạn, template chỉ in **Điều gì đã thay đổi** khi thay đổi không có tiêu đề |
| Không note nào được so sánh có thay đổi này | Bình thường: thay đổi không liên quan đến audience nào được so sánh |

Hai lý do cuối được thu gọn, vì một release lớn có thể có hàng chục văn bản như vậy. Note do một người
viết hoặc sửa không phải bản dịch nên không được so sánh, và trang nêu tên audience của nó.

**Đọc kết quả.** Mỗi thuật ngữ có các cách nó được dịch, và mỗi cách mở ra các văn bản có cách đó.
ReleaseFlow chỉ giữ một thuật ngữ khi tìm thấy nó trong từng bản gốc được dẫn, tìm thấy từng cách dịch
trong bản dịch được dẫn, và còn ít nhất hai cách trong ít nhất hai văn bản. ReleaseFlow không biết được
một cách có thật sự là bản dịch của thuật ngữ đó hay không. Thuật ngữ đã có trong [bảng thuật ngữ](#glossary) không
nằm trong danh sách mà được nêu bên dưới, cùng mục đã khiến nó được bỏ qua.

**Một lần kiểm tra không tìm ra hết.** AI chỉ liệt kê một phần các thuật ngữ được dịch khác nhau, và lần
kiểm tra khác trên cùng văn bản có thể liệt kê những thuật ngữ khác. gpt-6-luna đã được hỏi ba lần về mỗi
release trong hai release của dbvault, dự án dùng để kiểm thử ReleaseFlow. Với v1.4.0, 5 trong 13 thuật ngữ
được liệt kê có trong cả ba câu trả lời. Với v0.2.0, một release lớn hơn, con số đó là 3 trong 25, và hai
trong ba câu trả lời bỏ sót "client", thuật ngữ được dịch theo ba cách ở đó. Vì vậy danh sách trống không
chứng minh các bản dịch đã thống nhất, và kiểm tra thêm một lần có thể đáng chi phí. Trang giữ danh sách mới
nhất trong lúc một lần kiểm tra khác đang chạy, và cả khi lần đó thất bại. Khi có câu trả lời, lần kiểm tra
mới sẽ thay danh sách này.

Để thống nhất một thuật ngữ, hãy cho nó một bản dịch cố định trong [bảng thuật ngữ](#glossary). Cạnh mỗi
cách dịch, liên kết **Thêm vào bảng thuật ngữ** mở biểu mẫu của chính bảng thuật ngữ, đã điền thuật ngữ và
cách dịch đó, cho quản trị viên. Không có gì được lưu cho tới khi bạn thêm, nên hãy sửa lại từ ngữ trước
nếu cần: chúng được ghi đúng như văn bản viết, kể cả chữ hoa. Thuật ngữ hoặc cách dịch dài hơn 100 ký tự
không có liên kết, vì bảng thuật ngữ không nhận. Release sau sẽ dùng bản dịch đó; với release này, hãy
[dịch lại một note đã publish](#correcting-a-published-note) hoặc sửa note.

**Khi không hoàn thành.** Trang cho biết vì sao một lần kiểm tra không thành công và số token nhà cung
cấp báo: câu trả lời bị từ chối hay bị cắt vẫn có thể bị tính phí. Bạn có thể hỏi lại khi muốn. Nếu bản
dịch thay đổi trước khi bắt đầu kiểm tra, không có gì được gửi. Nếu bản dịch thay đổi sau đó, kết quả
vẫn còn và ghi rõ là được lập từ bản dịch trước đó.

Bản triển khai giới hạn độ lớn của một lần kiểm tra bằng
[`RELEASEFLOW_TERM_CHECK_MAX_INPUT_TOKENS`](configuration.md#ai). Release vượt giới hạn
sẽ ghi rõ điều đó và không kiểm tra được.

Mọi thành viên xem được kết quả trên trang release và trong API
(`GET …/releases/{releaseId}/term-checks`). Kết quả không bao giờ có trên changelog công khai, trong feed
của changelog đó, hay trong bất cứ thứ gì một Action gửi đi.

## Release {#releases}

Mở **Release** để chuẩn bị các release của một Project. Trang này tạo release với một phiên bản
(tối đa 50 ký tự), một bản tóm tắt không bắt buộc, một thời điểm phát hành dự kiến theo UTC
không bắt buộc, một **hướng dẫn nâng cấp** không bắt buộc, và **release trước**, đồng thời liệt kê các release của Project kèm bộ lọc theo trạng thái và số
lượng. Một Project có thể chuẩn bị nhiều release cùng lúc, và mỗi thay đổi thuộc về tối đa một
release.

![Các release của một Project theo trạng thái: bốn release đã publish, không có release nào ở nháp, review hay đã duyệt](assets/release-notes/rn-5-releases.webp)

**Hướng dẫn nâng cấp** là một địa chỉ `http://` hoặc `https://` đầy đủ, tối đa 2.000 ký tự, không
có tên người dùng hay mật khẩu; query và fragment đều được phép. Khi release có thay đổi phá vỡ
tương thích, cảnh báo trong mọi note sẽ liên kết **đọc hướng dẫn nâng cấp** tới địa chỉ này, và
nếu [phần cuối](#footer) của một audience có hướng dẫn này thì note của audience đó dẫn tới nó ở mọi
release, dù có thay đổi phá vỡ tương thích hay không; hai preset operator và contributor đều như
vậy. **Release trước** là một release đã publish của
cùng Project mà các note so sánh release này với nó. Release mới theo release được publish gần
nhất của Project, trừ khi một người chọn release khác hoặc không chọn release nào; lựa chọn đó
giữ nguyên khi có release khác được publish sau. Release trước chỉ sửa được khi release còn là
nháp; hướng dẫn nâng cấp, như bản tóm tắt, còn sửa được khi release đang review hoặc đã duyệt
(xem [Sửa một release đã duyệt](#editing-an-approved-release)).

Một release đi qua bốn bước, hiển thị ở đầu trang của nó:

1. **Nháp.** Thêm những thay đổi đã xử lý xong, từng cái một hoặc bằng **Thêm tất cả**. Thay đổi
   còn cần review vẫn thêm được; phần review của release sẽ quyết định nó. Thay đổi mà quản trị
   viên đã [loại khỏi release](changes.md#excluding-a-change-from-releases) không được đề xuất.
   **Thêm tất cả** bỏ ra thay đổi tracker có phần việc đã được phát hành, và nêu tên từng cái
   (xem [Sau khi phát hành](#after-the-release)). Sửa phiên bản và bản tóm tắt, bỏ bớt thay đổi, rồi bấm **Yêu cầu review**, việc này cần ít nhất một thay đổi.
2. **Đang review.** Danh sách thay đổi được cố định, chỉ trừ việc từ chối. Trên tab **Review**,
   mỗi thay đổi nhận một quyết định: **Duyệt đúng như hiển thị** xác nhận category, cờ phá vỡ
   tương thích và cờ bảo mật của nó, **Sửa phân loại** sửa lại chúng, và **Từ chối** bỏ thay đổi khỏi release
   để nó dùng được cho release khác. Duyệt và sửa đều ghi người review lên chính thay đổi, giống
   hệt một lần review trong Hộp thay đổi, kèm ghi chú không bắt buộc. Mỗi lần như vậy cũng được
   giữ: dưới mỗi thay đổi, **Các lần review (n)** liệt kê mọi lần review của nó, mới nhất trước, từ
   Hộp thay đổi, từ các quyết định của một release kèm phiên bản của release đó, và từ việc gộp,
   giống như trong Hộp thay đổi (xem [Review của con người](changes.md#human-review)). Từ chối, đưa
   release về nháp hay huỷ bỏ release đều để nguyên danh sách đó. **Narrative (n/m)**, dưới mỗi thay
   đổi khi release đang review hoặc đã duyệt, đặt narrative của mọi audience đang dùng bên cạnh
   bằng chứng của thay đổi. Nó đếm các narrative có nội dung, trên tổng số audience đang dùng, nên
   "Không liên quan" mà không có chữ nào thì không được đếm. Bằng chứng gồm điều gì đã thay đổi,
   giới hạn và bước chuyển đổi của nó, các tệp đã thay đổi, và mô tả, được gập lại và cắt sau 4.000
   ký tự. Tiêu đề của danh sách đếm đủ mọi tệp, mười tệp đầu được liệt kê và tối đa chín mươi tệp
   nữa trong **Xem thêm n tệp**, còn danh sách dài hơn nói trước rằng nó bị cắt và có liên kết tới
   [mọi tệp](changes.md#change-inbox). Khi không có danh sách, nó nói nguồn không báo các tệp đã
   thay đổi hay không liệt kê được chúng, và một liên kết mở issue liên kết và lý do cần review của
   thay đổi trong Hộp thay đổi. Trên màn hình rộng, bằng chứng luôn nằm trong tầm nhìn bên cạnh các
   narrative và cuộn riêng, kể cả bằng bàn phím. Dòng của mỗi audience nói note của audience đó sẽ làm gì: mức liên quan mà note
   dùng cho thay đổi, câu đã bỏ khỏi narrative, [đoạn AI
   trích](changes.md#what-a-narrative-rests-on) hoặc việc AI không trích được đoạn nào, "Không có trong note của audience này" với một
   thay đổi không dành cho audience đó, hoặc, khi không có narrative, rằng note hiển thị thay đổi
   với tóm tắt trung lập, hoặc dùng tiêu đề của thay đổi. Nếu một ý chỉ có trong một narrative,
   hoặc cả mô tả lẫn tệp đã thay đổi đều không cho thấy điều đó, hãy xem lại ý đó. Đây chỉ là bằng chứng: bảng này
   không đánh dấu, không quyết định và không chặn gì. Thay đổi Unknown bắt buộc
   phải sửa. **Duyệt release** dùng được khi mọi thay đổi đã có quyết định. Một thay đổi mà tiêu
   đề, sau khi bỏ tiền tố Conventional Commit và key issue, còn dưới ba từ (`fix`, `update deps`)
   được đánh dấu **Cần viết tóm tắt**, trừ khi tóm tắt do người viết, hoặc AI viết nó từ một mô tả
   có ít nhất mười từ (không tính chú thích HTML) mà AI không đánh giá là thiếu ngữ cảnh. Tiêu đề
   ngắn như vậy không tự đứng được trong note, và AI không có gì khác thì chỉ nhắc lại được tiêu
   đề, nên việc duyệt phải chờ một người viết tóm tắt.
3. **Đã duyệt.** Người duyệt và thời điểm được ghi lại, và một release note được viết từ
   template cho mỗi audience ở mỗi ngôn ngữ release note (xem
   [Ngôn ngữ release note](#release-note-languages)). Kiểm tra tab của từng release note, sửa
   Markdown của một release note nếu cần (release note đó chuyển thành **Thủ công** và không còn
   theo template nữa), rồi chọn **Publish release này**.
4. **Đã publish.** Xem [Publish](#publishing).

![Release v1.3.0 đang review với cả 10 thay đổi đã có quyết định; release trước là v1.2.0 và không có hướng dẫn nâng cấp](assets/release-notes/rn-6-add-all.webp)

![Bảng narrative của một thay đổi: bằng chứng bên cạnh nội dung mỗi audience đọc; chỉ narrative của End user nói "từ lớn đến nhỏ", điều bằng chứng không nói, và nguồn không báo tệp đã thay đổi](assets/release-notes/rn-34-narratives-panel.webp)

Mọi thành viên đều làm được mọi bước, nên một người có thể tự chuẩn bị, review, duyệt và
publish cùng một release. ReleaseFlow ghi lại ai đã review từng thay đổi, ai đã duyệt và ai đã
publish, nhưng không yêu cầu hai người khác nhau.

### Issue liên kết lúc review {#linked-issues-at-review}

Yêu cầu review sẽ đọc lại, ở chế độ nền, mọi issue liên kết với các thay đổi của release từ Jira
hoặc Linear: trạng thái đọc lúc ghi nhận thay đổi có thể đã cũ nhiều tuần. Tab Review cho biết khi
nào việc đọc đang chạy, và khi có issue không đọc được. Một lần đọc thất bại được thử lại sau 2,
4, 8 … giây, tổng cộng năm lần; issue vẫn không đọc được thì giữ trạng thái đã ghi lại cùng thay
đổi. Đưa về nháp rồi yêu cầu review lại sẽ đọc lại mọi issue.

Note chỉ hiển thị trạng thái của một issue khi issue đã hoàn tất: thuộc nhóm **Done** của Jira,
hoặc là issue Linear đã hoàn thành hay đã huỷ. Issue được ghi nhận trước 1.2.0, hoặc đọc từ một
công cụ theo dõi không cho biết điều đó, được coi là chưa hoàn tất. Trong mục **Issue được liên
kết vẫn chưa hoàn tất**, tab Review liệt kê từng issue có trạng thái chưa hoàn tất trong khi thay
đổi của nó vẫn phát hành, kèm **Hiển thị trạng thái này**: thành viên chọn nút này cho phép mọi
note in đúng trạng thái đó, và ReleaseFlow ghi lại ai chọn và lúc nào. Issue đó sau đó chuyển
sang mục **Trạng thái chưa hoàn tất mà note hiển thị**, liệt kê, khi release đang review hoặc đã
duyệt, từng issue có trạng thái chưa hoàn tất mà một người đã chấp nhận: mã issue, trạng thái note
in ra, người đã chấp nhận với tên của họ lúc đó, và thời điểm. Một lần đọc sau trả về trạng thái
khác sẽ đưa issue ra khỏi danh sách đó và hỏi lại. `GET` của release cũng mang đúng những thông
tin này trên mỗi phần tử của `linkedIssues`: `key`, `status`, `open`, `accepted`, `accepterName`
và `acceptedAt`; note in `status` khi `accepted` là `true`. Cảnh báo này không bao giờ chặn việc
duyệt hay publish. Note được viết
lúc duyệt từ các trạng thái đã đọc tới khi đó; một lần đọc xong muộn hơn sẽ viết lại các note vẫn
theo template, cho tới khi release được publish.

![Một release đang review có các issue liên kết vừa được đọc lại: DBV-53, liên kết từ #69, vẫn In Progress, kèm nút Hiển thị trạng thái này](assets/release-notes/rn-16-issues-at-review.webp)

![Trạng thái chưa hoàn tất mà note hiển thị: một issue vẫn In Progress, được một quản trị viên chấp nhận kèm thời điểm](assets/release-notes/rn-20-accepted-statuses.webp)

### Gộp thay đổi tracker vào thay đổi mã {#folding-a-tracker-change-into-its-code-change}

Một thay đổi Jira hoặc Linear và pull request đã làm phần việc đó là cùng một phần việc, và nên
là một mục trong note. Khi release đang review, tab Review gợi ý gộp một **thay đổi tracker** vào
một **thay đổi mã** trong cùng release khi thay đổi mã có key của thay đổi tracker trong số
[issue liên kết](sources.md#linked-issues) của nó, hoặc khi có người đã xác nhận hai thay đổi là
[có thể trùng](changes.md#review-signals). Mỗi gợi ý nói rõ là trường hợp nào.

Gợi ý chỉ là bằng chứng, và không có gì tự được gộp. Gộp cần một lý do, ReleaseFlow điền sẵn,
như "`OPS-7` được theo dõi trong `#30`, thay đổi mang mục release note.", và có thể sửa; lý do
được lưu cùng lần gộp. Một thành viên chọn:

- **Gộp, và loại … khỏi mọi release** (quản trị viên, là nút đầu tiên với họ) loại thay đổi
  tracker khỏi mọi release, nên không release nào đưa ra nó nữa. Xem
  [Loại một thay đổi khỏi release](changes.md#excluding-a-change-from-releases).
- **Gộp, và từ chối … khỏi release này** đưa thay đổi tracker ra khỏi release như một quyết
  định review. Nó vẫn còn cho các release sau, nơi nó được đánh dấu là đã phát hành cùng thay
  đổi mã (xem [Sau khi phát hành](#after-the-release)).
- **Không phải cùng một việc** bỏ qua gợi ý: cả hai thay đổi được giữ, và không gợi ý nào cho
  thay đổi tracker đó được đưa ra lại trong release này.

Gợi ý nói trước mỗi cách bỏ ra để lại điều gì, trước khi bạn chọn.

![Gợi ý gộp trên tab Review của v1.6.0: gộp OPS-22 vào !18, thay đổi nêu nó là issue được liên kết, với lý do điền sẵn, Gộp và loại trước, Gộp và từ chối, và Không phải cùng một việc](assets/release-notes/rn-14-folding.webp)

Cả hai cách gộp đều giữ issue làm ngữ cảnh liên kết của thay đổi mã, thêm nó từ thay đổi tracker
khi thay đổi mã chưa liệt kê; issue được thêm như vậy được đọc từ công cụ theo dõi của nó tại thời
điểm review này, như các issue khác. Cả hai cách gộp cũng giữ các cờ của phần việc: thay đổi mã
trở thành phá vỡ tương thích hoặc bảo mật khi thay đổi tracker là như vậy. Gợi ý nói điều đó trước,
như "Chấp nhận sẽ đánh dấu #30 là bảo mật, như OPS-7", và việc chấp nhận được ghi thành lần review
của thay đổi mã và thành quyết định cho nó trong release, có nêu thay đổi đã được gộp. Thay đổi mã
còn Unknown cần được phân loại trước: `400 invalid_fold_decision`. Mỗi gợi ý được quyết định một lần, ghi lại ai quyết định và lúc
nào; release đưa về nháp vẫn giữ các quyết định của nó. Mục của thay đổi mã trên tab Review nêu
từng thay đổi tracker đã gộp vào nó, ai gộp và vì sao.

Một cặp không có gì ràng buộc, như một story và pull request được viết riêng cho nó, thì không
được gợi ý. **Gộp vào…** trên mục của thay đổi tracker cho người review chọn thay đổi mã trong
release này mang phần việc của nó: cùng lý do và các cách bỏ ra, mọi bảo đảm ở trên, và bằng
chứng được ghi là do người đó chọn. Mỗi lựa chọn nói trước nó sẽ thêm cờ nào, như "`#27` docs: S3
storage guide: sẽ thành bảo mật". Một cặp đã được đánh dấu là không phải cùng một việc thì không
gộp theo cách này được, nhưng thay đổi tracker vẫn có thể được gộp vào thay đổi mã khác. Nếu cặp
đó có một gợi ý chưa được quyết định, chọn nó là quyết định gợi ý đó. ReleaseFlow không gợi ý
theo một ngưỡng tương đồng thấp hơn: trong các release của dbvault, story và pull request viết
riêng không đạt điểm cao hơn các phần việc khác nhau
([ADR-0041](adr/0041-linked-context-and-folding.md#amendment-2026-11-30-after-the-release-and-without-evidence)).

![Thẻ review của OPS-22 với Gộp vào… đang mở: chọn !18 làm thay đổi mã và đã viết lý do, trước khi gộp](assets/release-notes/rn-27-fold-into.webp)

![#67 sau khi OPS-17 được gộp vào: quyết định của nó là Đã sửa bởi dbvault Lead, và nó được đánh dấu bảo mật khi gộp OPS-17 vào](assets/release-notes/rn-15-folded-decision.webp)

```text
POST /api/projects/{projectId}/releases/{releaseId}/linked-issues/acceptance
     {"tracker": "JIRA" | "LINEAR", "key", "status"}
PUT  /api/projects/{projectId}/releases/{releaseId}/folding-suggestions/{trackerChangeId}/decision
     {"codeChangeId", "decision": "ACCEPT" | "DISMISS", "removal": "REJECT" | "EXCLUDE", "reason"}
POST /api/projects/{projectId}/releases/{releaseId}/folds
     {"trackerChangeId", "codeChangeId", "removal": "REJECT" | "EXCLUDE", "reason"}
```

Cả ba trả về release, với `linkedIssueRead` là `PENDING`, `RUNNING`, `SUCCEEDED` hoặc `FAILED`
(không có trước khi yêu cầu review), và liệt kê `linkedIssues` (mỗi mục có `tracker`, `key`,
`recordedStatus`, `statusAtReview`, `read`, `status`, `open`, `accepted`, `accepterName` và
`acceptedAt`), `foldingSuggestions` (mỗi mục có `addsBreaking` và `addsSecurity`) và
`foldDecisions` (mỗi mục có `evidence`: `LINKED_KEY`, `CONFIRMED_DUPLICATE` hoặc `CHOSEN`, và
`reason` của nó; một lần từ chối ghi trước `V43` không có lý do). Quyết định do một lần gộp tạo
ra nêu thay đổi tracker trong `foldedChangeId`. Một lần gộp và quyết định cho một gợi ý đều khoá
release trước tiên.

| Tình huống | Phản hồi |
| --- | --- |
| Chấp nhận một trạng thái khác với trạng thái đọc được lần cuối | `409 linked_issue_status_changed` |
| Chấp nhận trạng thái của một issue mà không thay đổi nào của release liên kết | `404 linked_issue_not_found` |
| Chấp nhận trạng thái khi release là bản nháp hoặc đã publish | `409 release_status_conflict` |
| Quyết định một gợi ý không được đưa ra, hoặc đã được quyết định | `404 folding_suggestion_not_found` |
| Chấp nhận mà không có `removal`, gộp mà không có lý do (từ chối hay loại), hoặc gộp thêm cờ vào một thay đổi Unknown | `400 invalid_fold_decision` |
| Gộp bằng tay một thay đổi không nằm trong release này, hoặc đã rời release | `400 invalid_fold_decision` |
| Gộp bằng tay thứ không phải thay đổi Jira hoặc Linear vào thay đổi GitHub hoặc GitLab | `400 invalid_fold_decision` |
| Gộp bằng tay một cặp đã được đánh dấu là không phải cùng một việc | `400 invalid_fold_decision` |
| Gộp bằng tay khi một trong hai thay đổi đang xử lý | `409 change_processing` |
| Gộp khi release không ở trạng thái đang review | `409 release_status_conflict` |
| Thành viên thực hiện loại | `403` |

#### Sau khi phát hành {#after-the-release}

Một lần gộp từ chối để thay đổi tracker vẫn còn để thêm, còn thay đổi mã của nó được phát hành
cùng release. Một release sau đánh dấu thay đổi đó trong **Thay đổi có thể thêm** và trong danh
sách của chính nó: "`DBV-49`: phần việc của nó đã được phát hành trong v1.3.0 cùng `#65`.", mỗi thay đổi mã mang
nó một câu, mới nhất trước, như lý do mà **Loại: đã phát hành** điền sẵn. Phần việc đã được
phát hành khi một thay đổi mã của một release đã publish liệt kê key của thay đổi
tracker, từ cùng công cụ theo dõi, trong số issue liên kết của nó (một lần gộp được chấp nhận sẽ
thêm key đó), hoặc khi có người đã xác nhận hai thay đổi là trùng. Dấu này đọc dữ liệu đã lưu,
không gọi công cụ theo dõi nào, và chỉ là bằng chứng: nó không bỏ ra hay chặn điều gì.

- **Thêm tất cả** bỏ ra thay đổi như vậy và nói rõ: "Đã bỏ ra 4 thay đổi tracker có phần việc đã
  được phát hành: DBV-49 (#65, v1.3.0), …". Thay đổi tracker có một thay đổi mã khác nằm trong
  release này, hoặc trong số các thay đổi được thêm, vẫn được thêm, để gợi ý gộp của nó được đưa
  ra. Thêm một thay đổi theo tên vẫn thêm nó như trước.
- **Loại: đã phát hành** (quản trị viên) loại một thay đổi còn có thể thêm, với lý do ReleaseFlow
  điền sẵn từ mọi thay đổi mã và release mang story đó, mới nhất trước, như "`DBV-49` đã được
  phát hành cùng `#65` trong v1.3.0, `#63` trong v1.2.0, những thay đổi mang mục release note của
  nó.". Thay đổi nằm trong release phải được bỏ ra hoặc từ chối trước, vì một thay đổi đã bị loại
  thì không nằm trong release nào.
- [Hộp thay đổi](changes.md#where-a-change-went) nói một thay đổi nằm trong release nào, và từng
  lần gộp đã đưa một thay đổi tracker ra khỏi một release.

![Một story có phần việc đã phát hành: vẫn có sẵn, được đánh dấu "đã được phát hành trong v1.5.0 cùng !17", kèm Loại: đã phát hành và lý do điền sẵn](assets/release-notes/rn-32-shipped-mark.webp)

`GET …/available-changes`, `changes` của một release và API thay đổi trả về `shippedWith` của mỗi
thay đổi: một danh sách `changeId`, `reference`, `releaseId` và `version`, rỗng với thay đổi mã và
với thay đổi tracker có phần việc chưa được phát hành.


Trước khi publish, một release có thể được đặt lịch hoặc bỏ lịch, đưa về nháp (từ trạng thái
đang review hoặc đã duyệt; việc này xoá các quyết định và lần duyệt nhưng không xoá các lần
review trên thay đổi của nó), hoặc bị huỷ bỏ (các thay đổi của nó lại dùng được). Đưa về nháp
cũng xoá các release note; duyệt lại sẽ viết release note mới.

![Thời điểm phát hành dự kiến của một release, theo UTC](assets/release-notes/rn-8-planned-time.webp)

Trước khi duyệt, phần xem trước cho thấy release note của mỗi audience sẽ viết gì. Một release
note bắt đầu bằng tiêu đề và bản tóm tắt của release và phần tổng quan **Có gì mới** kèm số
lượng, cảnh báo về thay đổi phá vỡ tương thích, rồi liệt kê thay đổi phá vỡ tương thích trước,
sau đó là thay đổi bảo mật, tính năng, sửa lỗi, hiệu năng, tài liệu và bảo trì, và kết thúc bằng
phần cuối của audience. Mỗi thay đổi được template của
audience viết ra từ bản tóm tắt trung lập và narrative của audience đó; khi không có bản tóm
tắt, tiêu đề pull request được dùng thay, sau khi bỏ tiền tố Conventional Commit. Các nhãn là
tiếng Anh hoặc tiếng Việt, theo ngôn ngữ đầu ra.

![Các note của một release, mỗi audience và ngôn ngữ một note; note operator đã được sửa tay và được đánh dấu là viết tay](assets/release-notes/rn-7-manual-note.webp)

Trong lúc review và sau khi duyệt, **Sửa tóm tắt** trên tab Review cho phép một người viết hoặc
sửa bản tóm tắt của một thay đổi, gồm cả loại bước chuyển đổi và giới hạn, và mức liên quan,
dòng tiêu đề, narrative của từng audience. Việc này dùng được dù AI đã viết hay chưa, và AI không
bao giờ thay thế điều một người đã chọn. Biểu mẫu chỉ cho thấy các audience đang dùng, và lưu nó
giữ nguyên narrative của một audience đã ngừng dùng. Qua API, narrative của mỗi audience là
`{"relevance": "NONE" | "BRIEF" | "FULL", "headline", "body"}` hoặc, như bên gọi viết trước khi có
mức liên quan gửi, một chuỗi trơn, tức narrative đầy đủ không có dòng tiêu đề. Narrative `FULL` mà
không có cả dòng tiêu đề lẫn nội dung sẽ không được giữ, vì nó không nói gì hơn việc không có
narrative; mức liên quan không xác định trả về `400 malformed_request`. Request không nêu `migrationKind`,
như bên gọi viết trước khi có trường này gửi, sẽ ghi `UNSPECIFIED` khi có bước và `NONE` khi không
có; loại không khớp với bước (`NONE` mà có bước, loại khác mà không có) trả về
`400 validation_failed`. Narrative của một audience đã ngừng dùng mà request bỏ qua vẫn được giữ.
Thay đổi ghi lại người đã viết, và các release note của một release đã duyệt mà
vẫn theo template sẽ được dựng lại. Release note phản ánh các thay đổi tại thời điểm duyệt: để
lấy một phân loại được sửa sau đó trong Hộp thay đổi, đưa release về nháp rồi duyệt lại. Xem
[ADR-0010](adr/0010-release-review-lifecycle.md) và
[ADR-0011](adr/0011-audience-release-notes.md).

![Sửa tóm tắt của một thay đổi: điều gì đã thay đổi, vì sao, chi tiết kỹ thuật, bước và loại chuyển đổi, giới hạn, và cho hai audience đầu mức liên quan, dòng tiêu đề và diễn giải; biểu mẫu còn tiếp](assets/release-notes/rn-13-edit-summary.webp)

REST client tuân theo cùng các quy tắc:

```text
GET    /api/projects/{projectId}/releases
POST   /api/projects/{projectId}/releases                                {"version", "summary", "plannedReleaseAt",
                                                                          "upgradeGuideUrl", "previousReleaseId"}
GET    /api/projects/{projectId}/releases/{releaseId}
PUT    /api/projects/{projectId}/releases/{releaseId}                    {"version", "summary", "upgradeGuideUrl", "previousReleaseId",
                                                                          "retranslationCharacters"}
DELETE /api/projects/{projectId}/releases/{releaseId}
PUT    /api/projects/{projectId}/releases/{releaseId}/schedule           {"plannedReleaseAt"} (null clears it)
GET    /api/projects/{projectId}/releases/{releaseId}/available-changes
POST   /api/projects/{projectId}/releases/{releaseId}/changes            {"changeIds": [...]} or {"allAvailable": true}
DELETE /api/projects/{projectId}/releases/{releaseId}/changes/{changeId} (remove, or reject during review)
POST   /api/projects/{projectId}/releases/{releaseId}/request-review
PUT    /api/projects/{projectId}/releases/{releaseId}/changes/{changeId}/decision
                                                                         {"action": "APPROVE" | "EDIT", "category", "breaking", "security", "note"}
POST   /api/projects/{projectId}/releases/{releaseId}/approve
POST   /api/projects/{projectId}/releases/{releaseId}/return-to-draft
POST   /api/projects/{projectId}/releases/{releaseId}/publish
POST   /api/projects/{projectId}/releases/{releaseId}/translations/retry
PUT    /api/projects/{projectId}/releases/{releaseId}/changes/{changeId}/summary
                                                                         {"whatChanged", "whyChanged", "technicalDetail", "migrationStep",
                                                                          "migrationKind", "limitations",
                                                                          "narratives": {"<code>": {"relevance", "headline", "body"} or "..."}}
GET    /api/projects/{projectId}/releases/{releaseId}/note-previews
GET    /api/projects/{projectId}/releases/{releaseId}/notes
PUT    /api/projects/{projectId}/releases/{releaseId}/notes/{noteId}     {"content"}
GET    /api/projects/{projectId}/releases/{releaseId}/notes/{noteId}/download
GET    /api/projects/{projectId}/release-assignments
```

`plannedReleaseAt` là một thời điểm ISO-8601 như `2026-10-01T09:00:00Z`; giá trị không kèm độ
lệch múi giờ được hiểu là UTC. Request tạo release bỏ `previousReleaseId` sẽ theo release được
publish gần nhất, còn request cập nhật bỏ `upgradeGuideUrl` hoặc `previousReleaseId` sẽ giữ giá trị
đó; `null` tường minh xoá giá trị. Quyết định bỏ `security` sẽ xác nhận cờ hiện tại của thay đổi,
như bên gọi viết trước khi có trường này gửi; ngoài trường hợp đó, `APPROVE` phải gửi đúng cờ mà
thay đổi đang có. Một release trả về `upgradeGuideUrl`, `previousReleaseId`, `previousVersion`, `changes`, `decisions` (`changeId`, `action`,
`reviewerName`, `note`, `decidedAt`), `reviewedCount`, `plannedReleaseAt`, `approvedAt`,
`approverName`, `summaryChange` và `upgradeGuideChange` (mỗi trường là `null`, hoặc tên `name` và
thời điểm `at` của lần đổi gần nhất sau khi duyệt), và `notes` (`id`, `audienceCode`,
`audienceName`, `language`, `content`, `autoRerender`, `lastEditorName`, `lastEditedAt`,
`updatedAt`, `translationStatus`: `READY`, `PENDING` hoặc
`FAILED`, và `glossaryStatus`: `NONE`, `PENDING`, `APPLIED` hoặc `NOT_APPLIED` kèm
`glossaryReason`, cùng `glossaryTexts` và `glossaryTextsWithoutGlossary`, và `foreignWords`,
[những từ có thể không phải tiếng Việt](#words-that-may-not-be-vietnamese), hoặc `null` khi không
kiểm tra), và `glossaries`: mỗi
ngôn ngữ note có [bảng thuật ngữ](#glossary) một mục, gồm `language`, `status`, `reason`, `texts`
và `textsWithoutGlossary`. Hai số đếm là số đoạn văn bản sau note và số đoạn được dịch không dùng
bảng thuật ngữ, và là null khi chưa đếm, trước V44 hoặc khi một bản dịch còn đang chờ. `NONE` nghĩa là ReleaseFlow không ghi nhận văn bản
đó có dùng bảng thuật ngữ: cặp ngôn ngữ của nó không có bảng thuật ngữ, hoặc văn bản do người viết.
Một note sửa tay hay một bản sửa đổi viết tay luôn là `NONE`, kể cả khi văn bản ban đầu được dịch
với bảng thuật ngữ. Trạng thái này không nói gì về bản dịch ban đầu đó. Tệp tải về có kiểu `text/markdown`, tên là
`<version>-<audience code>-<language>.md`. `release-assignments` liệt kê release (theo ID,
phiên bản và trạng thái) mà mỗi thay đổi của Project thuộc về. Các lỗi:

| Tình huống | Phản hồi |
| --- | --- |
| Thao tác không phù hợp với trạng thái của release | `409 release_status_conflict` |
| Yêu cầu review hoặc duyệt khi không có thay đổi nào | `409 release_empty` |
| Duyệt trước khi mọi thay đổi có quyết định | `409 release_review_incomplete` |
| Duyệt trong khi một thay đổi có tiêu đề dưới ba từ chưa có tóm tắt do người viết, và mô tả quá ít cho tóm tắt của AI; `detail` nêu tên các thay đổi đó | `409 change_summary_required` |
| Gửi `APPROVE` với phân loại khác phân loại hiện tại của thay đổi, kể cả cờ bảo mật | `409 classification_changed` |
| Hướng dẫn nâng cấp không phải địa chỉ `http://` hoặc `https://` đầy đủ, có tên người dùng hay mật khẩu, hoặc dài hơn 2.000 ký tự | `400 invalid_upgrade_guide_url` |
| Release trước không phải một release đã publish của Project này | `400 invalid_previous_release` |
| `unknown` hoặc một category không được hỗ trợ trong quyết định | `400 invalid_change_review` |
| `APPROVE` một thay đổi Unknown, dù có nêu category nào: approve giữ nguyên phân loại hiện tại, nên thay đổi Unknown phải dùng `EDIT` kèm một category | `400 invalid_change_review` |
| Thời điểm phát hành dự kiến không đọc được hoặc đã qua | `400 invalid_release_schedule` |
| Thay đổi đang xử lý hoặc đã thuộc một release khác | `409 change_not_releasable` |
| Thay đổi đã bị loại khỏi release | `409 change_excluded` |
| Phiên bản đã được dùng trong Project này | `409 release_version_taken` |
| Sửa bản tóm tắt hoặc release note ở trạng thái không cho phép, hoặc đổi phiên bản hay release trước khi release không còn là nháp | `409 release_status_conflict` |
| Sửa một release đã duyệt mà sẽ dịch nhiều hơn bản tóm tắt mới, khi không gửi kèm số ký tự phải dịch hoặc gửi một số không còn đúng | `409 release_edit_retranslates` |
| Template của audience không dựng được lúc duyệt | `409 release_note_render_failed` |
| Publish một release đã duyệt nhưng không có release note | `409 release_notes_missing` |
| Publish khi một release note vẫn đang dịch hoặc không dịch được | `409 translations_not_ready` |
| Bản tóm tắt hoặc release note rỗng, hoặc một trường vượt giới hạn | `400 validation_failed` |
| Thay đổi không tồn tại hoặc thuộc Organization khác | `404 change_not_found` |
| Release không tồn tại hoặc thuộc Organization khác | `404 release_not_found` |
| Release note không tồn tại trong release này | `404 release_note_not_found` |

### Trước khi Publish {#before-publishing}

Ngay trên **Publish release này**, trang Release đã duyệt liệt kê các Action của quy tắc Publish
đang bật sẽ bị bỏ qua hoặc thất bại, và các Action mà lần thất bại đó khiến không được chạy. Mỗi
quy tắc liệt kê các Action liên quan theo thứ tự, kèm Audience, ngôn ngữ và lý do. Khi một Action
bị bỏ qua, lượt chạy tiếp tục. Nếu thiếu Release note, quy tắc dừng tại đó: mọi Action sau nó, kể
cả Action lẽ ra gửi được, được ghi là sẽ không chạy. Khi Release được Publish, lượt chạy của quy
tắc đó kết thúc với trạng thái thất bại và để các Action này ở trạng thái chờ, không thử lần nào.
Chạy lại lượt chạy sẽ gửi lại Action thất bại, vẫn không có Release note, vì lượt chạy giữ các
Release note nó lấy lúc được tạo; các Action sau nó chỉ chạy khi Action đó thành công hoặc bị bỏ
qua. Để các Action này được gửi, quản trị viên có thể mở và sửa quy tắc trước khi Publish: bỏ
Action đang thất bại, hoặc chọn Audience và ngôn ngữ mà Release có Release note. Các cảnh báo
này không cản trở Publish.

![Trước khi publish, release đã duyệt liệt kê các Action của quy tắc sẽ bị bỏ qua, thất bại hoặc không chạy: Slack, Email và Microsoft Teams (Operator) và Confluence (Database administrators) của R1 Announce sẽ bỏ qua vì release không có gì liên quan tới Audience của chúng, kèm liên kết sửa quy tắc](assets/release-notes/rn-29-publication-warnings.webp)

Quy tắc có thể thay đổi, Audience có thể ngừng dùng, Release note có thể được sửa hoặc thay đổi
có thể được Review lại trước khi Action chạy. Tải lại trang sau khi sửa. Danh sách chỉ xét quy
tắc Publish. Quy tắc thủ công, theo lịch, nhắc trước giờ phát hành hoặc qua yêu cầu có chữ ký
có thể chạy vào lúc khác. Sau khi Publish, xem lượt chạy để biết Action nào đã bị bỏ qua hoặc
thất bại. Mục **Đã gửi tới đâu** cho biết mỗi nơi nhận đã nhận bản sửa đổi nào.

### Sửa một release đã duyệt {#editing-an-approved-release}

Bản tóm tắt và hướng dẫn nâng cấp của một release sửa được khi release đang review hoặc đã duyệt,
không cần đưa nó về nháp: các thay đổi, quyết định của chúng và lần duyệt vẫn giữ nguyên. Trên
trang của release, sửa chúng ở **Thông tin release** rồi chọn **Lưu thông tin**, hoặc **Lưu và
dịch lại** khi trang yêu cầu. Phiên bản và release trước quyết định tag, các note và liên kết so
sánh, nên chỉ đổi được ở bản nháp; muốn đổi một trong hai, dùng **Đưa về nháp**. Xem
[ADR-0047](adr/0047-editing-an-approved-release.md).

Bản tóm tắt là văn bản thuần, không phải Markdown: Markdown trong đó hiển thị đúng như đã viết,
và một đoạn code trong đó được dịch như phần còn lại.

Khi release đã duyệt:

- **Release cho biết những gì đã đổi sau khi duyệt.** Ở **Thông tin release**, trang hiển thị **Tóm tắt
  được** một người **đổi sau khi duyệt, lúc** một thời điểm, và tương tự cho hướng dẫn nâng cấp, để
  người publish biết người duyệt chưa đọc nội dung đó. Thành viên bị xoá sau này vẫn giữ tên đã
  ghi lúc đó. Đưa về nháp xoá cả hai, cùng với lần duyệt.
- **Các note còn theo template được dựng lại** với nội dung mới. Note do người sửa giữ nội dung của
  nó; trang liệt kê từng note được sửa trước lần thay đổi gần nhất là vẫn hiển thị bản tóm tắt
  hoặc liên kết cũ, để có thể sửa cả note đó.
- **Bản tóm tắt mới được dịch trước khi release có thể publish.** Lưu không bao giờ gọi DeepL:
  bản dịch của bản tóm tắt được đưa vào hàng đợi, và việc publish chờ đến khi mọi note sẵn sàng
  lại. Chỉ bản tóm tắt mới được gửi, một lần cho mỗi ngôn ngữ; hướng dẫn nâng cấp không được dịch,
  nên đổi nó không gửi gì.
- **Nếu ngữ cảnh Project hoặc một bảng thuật ngữ đã đổi kể từ lần duyệt,** việc dựng lại note sẽ
  dịch mọi văn bản của release theo ngữ cảnh và bảng thuật ngữ mới, như khi sửa tóm tắt của một
  thay đổi. Khi đó trang giữ lại lần sửa và cho biết sẽ gửi bao nhiêu ký tự tới DeepL. Với mỗi
  ngôn ngữ, một đoạn văn xuất hiện ở nhiều thay đổi, nhiều trường hoặc trong tóm tắt release chỉ
  được tính một lần nếu cùng ngữ cảnh và phiên bản bảng thuật ngữ. Lưu lần nữa để xác nhận.
  Không có nhà cung cấp dịch thì không gửi gì và không giữ lại gì.

![Một release đã duyệt có tóm tắt và hướng dẫn nâng cấp bị đổi sau khi duyệt: biểu mẫu, phần giải thích, và ai đổi mỗi thứ, lúc nào; việc duyệt vẫn giữ](assets/release-notes/rn-31-edited-after-approval.webp)

Client REST gửi cùng `PUT …/releases/{releaseId}` như với bản nháp, bỏ phiên bản và release trước
hoặc gửi đúng giá trị hiện tại. Một lần sửa bị giữ lại vì bản dịch trả về
`409 release_edit_retranslates` kèm `characters`, số ký tự hiện tại, và `languages`; gửi lại với
`"retranslationCharacters"` bằng đúng số đó. Một số không còn khớp, vì có gì đó đã đổi trong lúc
đó, nhận lại cùng câu trả lời với số mới. Không có gì được lưu cho đến khi số khớp.

`updatedAt` của một note là lúc nội dung của nó đổi lần gần nhất khi đã sẵn sàng: trong lúc ngôn
ngữ của note đang được dịch, hoặc sau khi một bản dịch thất bại, note có thể hiển thị nội dung
chưa dịch của các thay đổi, và `updatedAt` vẫn giữ nguyên. `lastEditedAt` là lúc một người sửa
note lần gần nhất, hoặc `null` với note chưa ai sửa. Một note được người sửa trước Flyway `V42`
trên một release đã publish không có `lastEditedAt`.

## Publish {#publishing}

Trên trang của một release đã duyệt, mở **Publish release này**. Publish sẽ cố định release note
của mọi audience, cùng với người publish và thời điểm publish. Sau đó trang chỉ còn để đọc. Nó
hiển thị người đã duyệt và người đã publish release, và có một tab cho mỗi audience và ngôn ngữ
với release note đã dựng, Markdown của nó, nút **Sao chép**, và liên kết **Tải về** để dùng cho
GitHub Releases hoặc một changelog. Tệp tải về có tên `<version>-<audience>-<language>.md`.

![Release v1.3.0 đã publish: note Contributor · vi đã dịch, bảng thuật ngữ được gửi kèm mọi bản dịch, cùng nút Sao chép và Tải về Markdown](assets/release-notes/rn-9-publish.webp)

Một release đã publish không sửa, đặt lịch, review, huỷ bỏ, gỡ publish hay đổi nội dung được, và
các release note như lúc publish của nó không bao giờ thay đổi. Các thay đổi của nó vẫn sửa được
trong Hộp thay đổi, nhưng release note đã publish giữ nguyên những gì đã publish; quản trị viên sửa
một note bằng cách thêm một bản sửa đổi
([Sửa một release note đã publish](#correcting-a-published-note)). Trigger của PostgreSQL bảo đảm điều này
kể cả khi chạy SQL trực tiếp. Xem
[ADR-0005](adr/0005-immutable-release-note-snapshots.md) và
[ADR-0011](adr/0011-audience-release-notes.md).

REST client gọi `POST /api/projects/{projectId}/releases/{releaseId}/publish`. Lời gọi trả về
release với `status`, `publishedAt`, `publisherName` và `notes`. Trước khi publish, `preview`
nhóm các thay đổi hiện có của release vào các section của release note; sau khi publish,
`preview` rỗng và các release note nằm trong `notes`. `markdown` là null, trừ release được publish
trước Flyway `V13`. Publish một release
chưa duyệt trả về `409 release_status_conflict`; mọi thao tác trên một release đã publish trả về
`409 release_published`.

### Sửa một release note đã publish {#correcting-a-published-note}

Một release note đã publish không bao giờ bị sửa tại chỗ. Quản trị viên sửa nó bằng cách thêm
một bản sửa đổi: note như lúc publish vẫn là bản sửa đổi 1, và mỗi lần sửa là số tiếp theo, kèm
lý do, tên của người sửa như lúc đó, và thời điểm
([ADR-0046](adr/0046-correcting-a-published-note.md)).

Trên release đã publish, mở tab của note và chọn **Sửa note này**. Trang bắt đầu từ bản sửa đổi
mới nhất của note. Sửa Markdown của nó, viết lý do bằng chính ngôn ngữ của note (tối đa 500 ký
tự; lý do được lưu cùng bản sửa đổi và là điểm bắt đầu cho lý do của lần chạy gửi bản sửa, tức
điều mà nơi nhận đã sửa hiển thị), rồi chọn **Xem khác biệt**. Nút **Lưu thành
bản sửa đổi 3**, hay số tiếp theo nào đó, chỉ xuất hiện khi khác biệt đã được hiển thị, và việc
lưu bị từ chối nếu nội dung đổi sau đó. Note của một audience đã ngừng dùng cũng được sửa như vậy.

![Sửa tay một note đã publish: tiêu đề 'verify' được thêm mạo từ, lý do, và khác biệt so với bản sửa đổi 1 với một dòng bỏ và một dòng thêm](assets/release-notes/rn-25-correct-this-note.webp)

**Dựng lại** điền vào trình soạn thảo note do bộ viết hiện nay dựng: từ chính template và footer
của nó như lúc duyệt, các thay đổi của release như hiện nay, và, với một note đã dịch, các bản dịch
mà release đã được publish cùng, với placeholder, định danh viết thường có gạch nối, tên có dấu
chấm và code span được viết như nguồn viết chúng
([ADR-0040](adr/0040-translation-placeholders.md)). Không có gì được gửi tới DeepL hay AI. Khác
biệt so với bản sửa đổi mới nhất được hiển thị ngay. Lưu nguyên như vậy, nội dung được ghi là dựng
lại và chỉ nhận đã dùng bảng thuật ngữ đúng như các bản dịch đó đã dùng; mọi chỉnh sửa sẽ biến nó
thành một lần sửa tay. Một đoạn văn mà release không được publish cùng bản dịch của nó, chẳng hạn
một tóm tắt được viết lại sau đó, vẫn chưa được dịch. Bản xem trước đánh dấu từng trường thiếu bản
dịch và chỉ tính số ký tự của đoạn văn trùng nhau một lần cho mỗi bản dịch. Khi còn thiếu bản dịch,
bạn có thể sửa note bằng tay, hoặc dịch lại nó. Note do một người viết, trước khi publish hay ở một
lần sửa sau đó, và note của một audience đã ngừng dùng, chỉ được sửa bằng tay.

![Dựng lại một note đã publish: thông báo đây là note được dựng lại bằng bộ viết hiện nay, Markdown đã sửa, lý do, và phần đầu của khác biệt so với bản sửa đổi 1, nơi "dbvault-CLI" thành "dbvault-cli"](assets/release-notes/rn-24-render-again.webp)

**Dịch lại** cũng dựng note như vậy, nhưng mỗi đoạn văn note dùng (các trường tóm tắt của thay đổi,
tóm tắt release, và headline cùng narrative của audience này) được tra theo ngữ cảnh Project và
bảng thuật ngữ của cặp ngôn ngữ như hiện nay, thay vì như lúc release được publish. Đó là cách một
thay đổi bảng thuật ngữ hay một ngữ cảnh Project mới tới được một note đã publish. Nếu cả hai không
đổi từ khi publish, mọi đoạn văn được trả lời từ bộ nhớ đệm và không có gì được gửi đi, nhưng bản
xem trước là nội dung mà **Dựng lại** sẽ cho ra, không phải lúc nào cũng là nội dung như lúc được
lưu: các sửa chữa của ADR-0040 vẫn được áp dụng, nên nội dung có thể khác bản đã publish, chẳng hạn ở chữ hoa chữ thường của một định danh. Nếu
có, trang đếm các đoạn văn chưa có câu trả lời và số ký tự gửi chúng sẽ tốn,
và **Gửi tới DeepL** chỉ gửi những đoạn đó, qua hàng đợi dịch, như các job dịch thông thường: đồng bộ
bảng thuật ngữ, số lần thử lại có giới hạn, và việc dừng khi gặp `456` đều như lúc duyệt. Trang cho
biết bao nhiêu đoạn văn đang chờ; hãy bấm **Dịch lại** khi chúng xong. Một lần dịch thất bại đề xuất
**Thử dịch lại** với số ký tự của riêng nó. Một lần dịch xong không ghi gì vào note: lưu nguyên bản
xem trước sẽ ghi một bản sửa đổi được dịch lại, chỉ nhận đã dùng bảng thuật ngữ khi mọi bản dịch đứng
sau nó đã dùng đúng phiên bản nó yêu cầu, và một bản xem trước còn thiếu đoạn văn không thể lưu như
một lần dịch lại: trang không đề xuất lưu nó, dù dựng lại hay dịch lại, cho tới khi nó được sửa bằng
tay. Một note không bao giờ được dịch sang một ngôn ngữ nó chưa có. Dịch lại bị từ chối
với note do một người viết, một audience đã ngừng dùng, một ngôn ngữ Organization không còn viết, và
khi chưa cấu hình nhà cung cấp dịch. Không có yêu cầu AI nào.

![Trang Sửa note Contributor bằng vi sau khi Dịch lại: 81 đoạn văn chưa có bản dịch theo bảng thuật ngữ hiện nay, gửi tới DeepL tốn 12.530 ký tự](assets/release-notes/rn-35-translate-again.webp)

Sau khi lưu, bản sửa đổi mới nhất chính là note ở mọi nơi note được đọc mà không nêu số: tab của
nó, **Sao chép**, **Tải về**, và nội dung một lần chạy automation mới gửi đi. Lưu không gửi gì đi,
nên mỗi nơi nhận giữ những gì nó nhận lần cuối. Dưới mỗi note, **Các bản sửa đổi** liệt kê mọi bản
sửa đổi, mới nhất trước, với cách nội dung được tạo ra, thời điểm, người sửa, lý do, khác biệt so
với bản trước, Markdown của nó, và một tệp tải về tên `<version>-<audience>-<language>.r<n>.md`.
**Đã gửi tới đâu** liệt kê mỗi action automation đã gửi note, cùng bản sửa đổi nó mang theo, và
đánh dấu **Chưa cập nhật** khi note đã được sửa kể từ đó. Bên cạnh một nơi nhận mà biểu mẫu sửa
của quy tắc sẽ đề xuất, nút **Gửi bản sửa** của quản trị viên mở biểu mẫu đó
([Gửi một bản sửa](automation.md#delivering-a-correction)); bên cạnh nơi khác, trang nêu lý do của
biểu mẫu, và bên cạnh một bài viết Zendesk nó ghi **Sửa trực tiếp trong Zendesk**, liên kết tới bài viết,
kèm tệp tải về của bản sửa đổi mới nhất để sửa theo.
Một bản sửa đổi không bao giờ bị đổi hay
xoá; chỉ một bản mới hơn thay thế nó. Mọi thành viên đều đọc được các bản sửa đổi; chỉ quản trị
viên được sửa.

![Các bản sửa đổi của một note, mới nhất trước (sửa tay, dựng lại, như lúc publish), mỗi bản có lý do và khác biệt, và nơi nó đã tới: changelog công khai ở bản 3, Zendesk còn ở bản 1 với Sửa trực tiếp trong Zendesk](assets/release-notes/rn-26-note-revisions.webp)

REST client gọi `POST /api/projects/{projectId}/releases/{releaseId}/notes/{noteId}/revisions`
với `{"corrects", "content", "reason"}`, trong đó `corrects` là số của bản sửa đổi đang được sửa,
và nhận `201` cùng bản sửa đổi mới. Để dựng lại, client đọc
`GET …/notes/{noteId}/correction-preview?origin=RENDERED`, lời gọi trả về `content`, `previewHash`,
`changed`, `missingTexts`, `missingCharacters` và `foreignWords` của riêng bản xem trước, mà bản
sửa đổi sẽ giữ, rồi lưu nó với
`{"origin": "RENDERED", "corrects", "previewHash", "reason"}`. Dựng lại bị từ chối với note do một
người viết bằng `409 release_note_manual` và với một audience đã ngừng dùng bằng
`409 audience_retired`; lưu một bản xem trước mà việc dựng lại không còn cho ra bị từ chối bằng
`409 release_note_preview_changed`, và một bản có đoạn văn chưa dịch bằng
`409 release_note_render_incomplete`. Để dịch lại, client đọc
`GET …/correction-preview?origin=TRANSLATED`, lời gọi thêm `characters`, số ký tự gửi các đoạn văn
còn thiếu sẽ tốn lúc này, và `translation`: `NONE` khi chưa có gì được gửi cho chúng, `PENDING` khi
một bản dịch đang chờ, `FAILED` khi một bản dịch thất bại, và `READY` khi mọi đoạn văn đã có câu trả
lời. Client gửi các đoạn văn còn thiếu bằng `POST …/notes/{noteId}/translations` với
`{"characters": n}`, đúng con số đã thấy, và nhận `202` cùng `characters`, `missingTexts` và
`translation`; một con số đã tăng kể từ đó bị từ chối bằng `409 release_note_translation_grown` cùng
`characters` hiện tại, còn một con số nhỏ hơn thì vẫn tiếp tục. Client lưu bản xem trước với
`{"origin": "TRANSLATED", "corrects", "previewHash", "reason"}`. Dịch lại bị từ chối như dựng lại,
và còn bị từ chối với một ngôn ngữ Organization không còn viết bằng
`409 release_note_language_not_written` và khi không có nhà cung cấp dịch bằng
`409 release_note_translation_unavailable`. Mọi `origin` khác ở bản xem trước là
`400 release_note_correction_origin_invalid`. Một bản sửa đổi không còn là mới nhất bị từ chối với
`409 release_note_revision_stale`, nội dung giống hệt bản mới nhất với
`409 release_note_correction_unchanged`, note của một release chưa publish với
`409 release_status_conflict`, và một thành viên với `403`.
`GET …/notes/{noteId}/download?revision={n}` tải về một bản sửa đổi; một số mà note không có là
`404 release_note_not_found`, và bất cứ gì không phải số nguyên dương là
`400 release_note_revision_invalid`.
