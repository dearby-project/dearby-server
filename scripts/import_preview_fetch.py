"""import-preview.sh가 부르는 내려받기 도우미(#176). 키는 환경 변수로만 받고, 출력과 오류에서 키를 가린다.

사용: python3 -I import_preview_fetch.py <dart|neis|groups|agencies|kcue> <폴더> [연도]
다시 돌리면 이미 받은 것은 건너뛰고 이어 받는다. 종료 코드 0이면 끝났거나 한도까지 받은 것, 1이면 멈춘 것이다.
"""
import io
import json
import os
import re
import sys
import time
import urllib.error
import urllib.parse
import urllib.request
import xml.etree.ElementTree as ET
import zipfile
from datetime import datetime, timezone

# 확인 필요: 공정위 두 API의 작업 경로와 소속회사 API의 호출 방식은 명세 페이지에 없어 공개 관례(/1130000/<서비스>/<서비스>Api)로 짐작했다.
# 실제로 맞지 않으면 환경 변수로 바꿔 돌린다. 행정표준코드(주소 + 작업 경로)와 OpenDART는 명세로 확인했다
# (행정표준코드는 명세에 End Point만 있고 작업 경로 getStanOrgCdList2는 짐작이다)
URLS = {
    "dart_corp": os.environ.get("DART_CORP_URL", "https://opendart.fss.or.kr/api/corpCode.xml"),
    "dart_company": os.environ.get("DART_COMPANY_URL", "https://opendart.fss.or.kr/api/company.json"),
    "groups": os.environ.get(
        "FTC_GROUPS_URL", "https://apis.data.go.kr/1130000/appnGroupSttusList/appnGroupSttusListApi"
    ),
    "affiliates": os.environ.get(
        "FTC_AFFILIATES_URL", "https://apis.data.go.kr/1130000/appnGroupAffiList/appnGroupAffiListApi"
    ),
    "neis": os.environ.get("NEIS_URL", "https://open.neis.go.kr/hub/schoolInfo"),
    "agencies": os.environ.get("STANORG_URL", "https://apis.data.go.kr/1741000/StanOrgCd2/getStanOrgCdList2"),
    # 대교협 대학별 학과정보(15158666). 2026-11-12 연세대학교 응답으로 확인했다
    "kcue": os.environ.get(
        "KCUE_URL", "https://apis.data.go.kr/B340014/SchoolMajorInfoService/getSchoolMajorInfo"
    ),
}
KEYS = [os.environ.get(n, "") for n in ("OPENDART_API_KEY", "NEIS_API_KEY", "DATA_GO_KR_SERVICE_KEY")]
KEYS = [k for k in KEYS if k]
DART_PAUSE = float(os.environ.get("DART_PAUSE_SECONDS", "0.2"))  # 요청 사이 간격
DART_DAILY_MAX = int(os.environ.get("DART_DAILY_MAX", "18000"))  # 개발 가이드: 일반적으로 20,000건 이상이면 제한
PAGE_PAUSE = float(os.environ.get("PAGE_PAUSE_SECONDS", "0.3"))
STALE_DAYS = 25  # 서버는 30일 지난 기업개황을 다시 받으려 하므로 그 전에 다시 받는다
KCUE_YEAR = os.environ.get("KCUE_SURVEY_YEAR", "2025")  # 조사년도. 2026-11-12에 2025로 받은 응답을 확인했다
KCUE_DROP = {"edcCrseLtrCtnt", "pwayEmplLtrCtnt"}  # 교육과정 · 진로 글: 행마다 수 KB이고 가져오기가 쓰지 않는다


class Limited(Exception):
    """공공데이터포털 일 트래픽 한도(returnReasonCode 22)"""


def scrub(text):
    text = str(text)
    for key in KEYS:
        text = text.replace(key, "***").replace(urllib.parse.quote(key, safe=""), "***")
    return text


def log(message):
    print(scrub(message), flush=True)


def get(name, url, params, retries=3):
    full = url + "?" + urllib.parse.urlencode(params)
    for attempt in range(retries):
        try:
            with urllib.request.urlopen(full, timeout=60) as response:
                return response.read()
        except urllib.error.HTTPError as e:
            if e.code < 500 or attempt == retries - 1:
                raise SystemExit(f"{name} 요청 실패: HTTP {e.code}")
        except (urllib.error.URLError, TimeoutError) as e:
            if attempt == retries - 1:
                raise SystemExit(f"{name} 요청 실패: {type(e).__name__}")
        time.sleep(2 * (attempt + 1))


def need(*names):
    missing = [n for n in names if not os.environ.get(n)]
    if missing:
        raise SystemExit("없는 키: " + ", ".join(missing))


def write(path, data):
    tmp = path + ".part"
    with open(tmp, "wb") as f:
        f.write(data)
    os.replace(tmp, path)


def fresh(path):
    return os.path.exists(path) and (time.time() - os.path.getmtime(path)) < STALE_DAYS * 86400


# ---- OpenDART ----------------------------------------------------------------------------------------------------

def dart(folder):
    need("OPENDART_API_KEY")
    key = os.environ["OPENDART_API_KEY"]
    companies = os.path.join(folder, "dart-companies")
    os.makedirs(companies, exist_ok=True)
    zip_path = os.path.join(folder, "corpCode.zip")
    if not fresh(zip_path):
        log("OpenDART corpCode.xml 받는 중")
        data = get("OpenDART corpCode", URLS["dart_corp"], {"crtfc_key": key})
        if not data.startswith(b"PK"):
            raise SystemExit("OpenDART corpCode 응답이 ZIP이 아님(키 오류 응답일 수 있음): " + scrub(data[:200].decode("utf-8", "replace")))
        write(zip_path, data)
    with zipfile.ZipFile(zip_path) as z:
        root = ET.fromstring(z.read(z.namelist()[0]))
    listed = [
        (row.findtext("corp_code", "").strip(), row.findtext("stock_code", "").strip())
        for row in root.iter("list")
    ]
    listed = [(c, s) for c, s in listed if c and s]  # 상장사(종목 코드 있음)만
    if not listed:
        raise SystemExit("corpCode.xml에 상장사가 없음")
    no_data_path = os.path.join(folder, "dart-no-data.txt")  # status 013(조회된 데이터 없음)은 다시 묻지 않는다
    no_data = set(open(no_data_path).read().split()) if os.path.exists(no_data_path) else set()
    log(f"상장사 {len(listed)}곳")
    calls = 0
    limited = False
    for code, _ in listed:
        target = os.path.join(companies, code + ".json")
        if code in no_data or fresh(target):
            continue
        if calls >= DART_DAILY_MAX:
            limited = True
            break
        time.sleep(DART_PAUSE)
        calls += 1
        body = get("OpenDART company", URLS["dart_company"], {"crtfc_key": key, "corp_code": code})
        status = json.loads(body).get("status")
        if status == "000":
            write(target, body)
        elif status == "013":
            no_data.add(code)
        elif status == "020":
            limited = True
            break
        else:
            raise SystemExit(f"OpenDART status {status} ({code}): 키 · IP 문제일 수 있어 멈춤")
        if calls % 200 == 0:
            log(f"  기업개황 {calls}건 받음")
    write(no_data_path, "\n".join(sorted(no_data)).encode())
    # 서버는 받아 둔 기업개황이 없는 회사를 만나면 키가 없어 멈추므로, 받은 회사만 담은 목록을 따로 만든다
    done = [(c, s) for c, s in listed if os.path.exists(os.path.join(companies, c + ".json"))]
    lines = ["<result>"] + [f"<list><corp_code>{c}</corp_code><stock_code>{s}</stock_code></list>" for c, s in done]
    write(os.path.join(folder, "corpCode-ready.xml"), ("\n".join(lines) + "\n</result>\n").encode())
    left = len([1 for c, _ in listed if c not in no_data and not os.path.exists(os.path.join(companies, c + ".json"))])
    log(f"기업개황 이번에 {calls}건 요청 · 받아 둔 회사 {len(done)}곳 · 남은 회사 {left}곳")
    if limited:
        log("일 한도에 닿아 여기까지 받았습니다. 내일 같은 명령으로 이어 받습니다.")


# ---- 공공데이터포털 쪽 응답 읽기 ----------------------------------------------------------------------------------

def parse_page(body, fmt):
    """(결과 코드, 총건수, 행 수)"""
    if fmt == "json":
        tree = json.loads(body.decode("utf-8-sig"))
        found = {}

        def walk(node):
            if isinstance(node, dict):
                for k, v in node.items():
                    if k in ("resultCode", "totalCount") and not isinstance(v, (dict, list)):
                        found.setdefault(k, v)
                    walk(v)
            elif isinstance(node, list):
                if node and all(isinstance(i, dict) for i in node):
                    found["rows"] = max(found.get("rows", 0), len(node))
                for i in node:
                    walk(i)

        walk(tree)
        return str(found.get("resultCode", "")), int(found.get("totalCount") or 0), found.get("rows", 0)
    root = ET.fromstring(body)
    # 공공데이터포털 게이트웨이 오류(키 · 한도 · 없는 서비스)는 resultCode 없이 OpenAPI_ServiceResponse로 온다.
    # 결과 코드가 비면 정상으로 보던 아래 검사에 걸리지 않으므로 그 사유 코드를 결과 코드로 쓴다
    code = (root.findtext(".//resultCode") or root.findtext(".//returnReasonCode") or "").strip()
    total = int((root.findtext(".//totalCount") or "0").strip() or 0)
    # 행이 <items> 아래 오는 응답(공공데이터포털 표준)은 그 아래만 센다. 아래 짐작은 머리글(<header>)도 행 하나로 세어
    # 빈 응답을 1행으로 보고 다음 쪽을 끝없이 부른다
    items = list(root.iter("items"))
    if items:
        return code, total, sum(len(list(i)) for i in items)
    counts = {}
    for parent in root.iter():
        children = list(parent)
        for tag in {c.tag for c in children}:
            if all(len(list(c)) > 0 for c in children if c.tag == tag):
                counts[tag] = max(counts.get(tag, 0), sum(1 for c in children if c.tag == tag))
    return code, total, max(counts.values(), default=0)


def paged(name, url, base, prefix, folder, fmt, size):
    """쪽마다 저장한다. 이미 받은 쪽(파일이 있음)은 다시 받지 않는다. 받은 파일 이름 목록을 돌려준다."""
    files, page, total, seen = [], 1, None, 0
    while True:
        path = os.path.join(folder, f"{prefix}-{page}.{fmt}")
        if not os.path.exists(path):
            time.sleep(PAGE_PAUSE)
            body = get(name, url, {**base, "pageNo": page, "numOfRows": size})
            code, count, rows = parse_page(body, fmt)
            # 행정표준코드(행정안전부)는 정상을 INFO-0으로, 자료 없음을 INFO-200으로 돌려준다(행 수와 상관없이 끝).
            # 공공데이터포털 표준은 자료 없음이 03, 일 트래픽 초과가 22다
            if code in ("INFO-200", "03"):
                break
            if code == "22":
                raise Limited(f"{name} 일 트래픽 한도")
            if code not in ("00", "0", "INFO-0", "INFO-000", ""):
                raise SystemExit(f"{name} 결과 코드 {code} (쪽 {page}): 키 · 주소 · 파라미터 확인")
            if rows == 0:
                break
            write(path, body)
        else:
            code, count, rows = parse_page(open(path, "rb").read(), fmt)
        files.append(path)
        total = count or total
        seen += rows
        # 받은 행이 총건수에 닿으면 끝(서버가 쪽 크기를 줄여 줘도 뒷부분을 놓치지 않게). 총건수가 없으면 덜 찬 쪽이 마지막 쪽이다
        if (total is not None and seen >= total) or (total is None and rows < size):
            break
        page += 1
    return files


def merge_xml(files, target, drop=()):
    """쪽 파일의 <items> 아래 행을 한 파일로 합친다. 서버는 가장 많이 되풀이되는 요소를 행으로 읽으므로, 행이 하나뿐인
    쪽(집단 하나의 소속회사 등)은 머리글(resultCode)과 구별되지 않아 잘못 읽는다. 행 요소를 못 찾으면 합치지 않고 None.
    drop의 칸은 빼고, 칸이 모두 같은 행은 하나만 둔다(겹쳐 받은 쪽)."""
    rows, seen = [], set()
    for path in files:
        for items in ET.parse(path).iter("items"):
            for row in list(items):
                for cell in [c for c in row if c.tag in drop]:
                    row.remove(cell)
                key = tuple((c.tag, c.text) for c in row)
                if key not in seen:
                    seen.add(key)
                    rows.append(row)
    if not rows:
        return None
    root = ET.Element("response")
    items = ET.SubElement(ET.SubElement(root, "body"), "items")
    items.extend(rows)
    ET.ElementTree(root).write(target, encoding="utf-8", xml_declaration=True)
    return target


def merge_affiliates(files_by_code, target):
    """소속회사 행(appnGroupAffi)에 집단 코드(unityGrupCode, {코드: 쪽 파일들})를 붙여 한 파일로 합친다.
    응답 행에 집단 코드가 없어서 서버가 어느 집단 소속인지 알 수 없기 때문이다."""
    rows = []
    for code, paths in files_by_code.items():
        for path in paths:
            for row in ET.parse(path).iter("appnGroupAffi"):
                ET.SubElement(row, "unityGrupCode").text = code
                rows.append(row)
    if not rows:
        return None
    root = ET.Element("response")
    items = ET.SubElement(ET.SubElement(root, "body"), "items")
    items.extend(rows)
    ET.ElementTree(root).write(target, encoding="utf-8", xml_declaration=True)
    return target


def groups(folder, year):
    need("DATA_GO_KR_SERVICE_KEY")
    key = os.environ["DATA_GO_KR_SERVICE_KEY"]
    out = os.path.join(folder, "ftc")
    os.makedirs(out, exist_ok=True)
    base = {"serviceKey": key, "presentnYear": f"{year}05"}  # 기준: 올해 5월
    group_files = paged("공정위 기업집단", URLS["groups"], base, "groups", out, "xml", 100)
    codes = []
    for path in group_files:
        codes += [e.text.strip() for e in ET.parse(path).iter("unityGrupCode") if e.text]
    codes = sorted(set(codes))
    log(f"기업집단 {len(codes)}곳")
    # 소속회사 API는 집단마다 부르고, 응답 행에는 집단 코드가 없다. 코드는 파일 이름(affi-<코드>-<쪽>.xml)에서 읽어 합칠 때 붙인다
    affiliate_files = {}
    for i, code in enumerate(codes, 1):
        affiliate_files[code] = paged("공정위 소속회사", URLS["affiliates"], {**base, "unityGrupCode": code}, f"affi-{code}", out, "xml", 100)
        if i % 20 == 0:
            log(f"  소속회사 {i}/{len(codes)}개 집단")
    merged_groups = merge_xml(group_files, os.path.join(out, "groups-merged.xml"))
    merged_affiliates = merge_affiliates(affiliate_files, os.path.join(out, "affiliates-merged.xml"))
    write(os.path.join(out, "groups.list"), (merged_groups or ",".join(group_files)).encode())
    if not merged_affiliates:
        raise SystemExit("공정위 소속회사를 한 건도 받지 못했습니다")
    write(os.path.join(out, "affiliates.list"), merged_affiliates.encode())
    log(f"기업집단 {len(group_files)}쪽 · 소속회사 {sum(map(len, affiliate_files.values()))}쪽 저장")


def neis(folder):
    """NEIS 학교기본정보를 쪽마다(1000개) 저장한다. 키 오류 · 트래픽 초과도 HTTP 200의 RESULT 코드로 오므로 코드를 본다."""
    need("NEIS_API_KEY")
    out = os.path.join(folder, "neis")
    os.makedirs(out, exist_ok=True)
    files, page = [], 1
    while True:
        path = os.path.join(out, f"schoolInfo-{page}.json")
        if os.path.exists(path):
            body = open(path, "rb").read()
        else:
            time.sleep(PAGE_PAUSE)
            body = get("NEIS", URLS["neis"], {"KEY": os.environ["NEIS_API_KEY"], "Type": "json", "pIndex": page, "pSize": 1000})
        text = body.decode("utf-8-sig")
        tree = json.loads(text)
        code = None
        rows = 0

        def walk(node):
            nonlocal code, rows
            if isinstance(node, dict):
                if "RESULT" in node and isinstance(node["RESULT"], dict):
                    code = node["RESULT"].get("CODE")
                if "CODE" in node and code is None and "MESSAGE" in node:
                    code = node["CODE"]
                if isinstance(node.get("row"), list):
                    rows = len(node["row"])
                for v in node.values():
                    walk(v)
            elif isinstance(node, list):
                for v in node:
                    walk(v)

        walk(tree)
        if code == "INFO-200":
            break
        if code != "INFO-000":
            raise SystemExit(f"NEIS 결과 코드 {code} (쪽 {page}): 키 확인")
        if not os.path.exists(path):
            write(path, body)
        files.append(path)
        if rows < 1000:
            break
        page += 1
    write(os.path.join(out, "files.list"), ",".join(files).encode())
    log(f"NEIS 학교기본정보 {len(files)}쪽 저장")


def agencies(folder):
    need("DATA_GO_KR_SERVICE_KEY")
    out = os.path.join(folder, "stanorg")
    os.makedirs(out, exist_ok=True)
    files = paged(
        "행정표준코드", URLS["agencies"], {"serviceKey": os.environ["DATA_GO_KR_SERVICE_KEY"], "type": "json"},
        "stanorg", out, "json", 1000,
    )
    if not files:
        raise SystemExit("행정표준코드를 한 건도 받지 못했습니다")
    write(os.path.join(out, "files.list"), ",".join(files).encode())
    log(f"행정표준코드 {len(files)}쪽 저장")


# ---- 대교협 대학별 학과정보 ------------------------------------------------------------------------------------------

def xlsx_rows(path):
    """XLSX 첫 시트를 열 이름 → 값의 행으로(서버 OtherFormats.xlsx와 같은 규칙: 첫 줄이 열 이름, 공유 · 인라인 문자열과 숫자)"""
    ns = "{http://schemas.openxmlformats.org/spreadsheetml/2006/main}"
    with zipfile.ZipFile(path) as z:
        names = z.namelist()
        strings = []
        if "xl/sharedStrings.xml" in names:
            strings = ["".join(t.text or "" for t in si.iter(ns + "t")) for si in ET.fromstring(z.read("xl/sharedStrings.xml")).iter(ns + "si")]
        sheets = sorted((n for n in names if re.fullmatch(r"xl/worksheets/sheet\d+\.xml", n)), key=lambda n: int(re.findall(r"\d+", n)[0]))
        sheet = ET.fromstring(z.read(sheets[0]))
    rows = []
    for row in sheet.iter(ns + "row"):
        cells = {}
        for c in row.iter(ns + "c"):
            letters = re.match(r"[A-Z]+", c.get("r", "")).group(0)
            column = 0
            for ch in letters:
                column = column * 26 + ord(ch) - 64
            value = "".join(t.text or "" for t in c.iter(ns + "t")) if c.get("t") == "inlineStr" else c.findtext(ns + "v") or ""
            cells[column - 1] = strings[int(value)] if c.get("t") == "s" else value
        rows.append([cells.get(i, "").strip() for i in range(max(cells) + 1)] if cells else [])
    header = rows[0]
    return [dict(zip(header, r + [""] * (len(header) - len(r)))) for r in rows[1:] if any(r)]


def university_names(path):
    """universities.xlsx의 살아 있는(폐교 아닌) 행 학교명에서 첫 "(" · 공백 앞만 모은다. API가 학교명 앞부분으로 찾아
    "연세대학교" 하나로 연세대학교(미래) · 연세대학교 교육대학원까지 오기 때문이다(2026-11-12 연세대 응답으로 확인)."""
    names = {
        re.split(r"[ (]", row["학교명"].strip(), maxsplit=1)[0]
        for row in xlsx_rows(path)
        if row.get("학교명") and "폐" not in row.get("학교상태", "")
    }
    return sorted(n for n in names if n)


def kcue(folder):
    """학교 이름마다 학과정보를 쪽(999행씩 요청)마다 저장하고, 교육과정 · 진로 글을 뺀 행을 kcue/departments-merged.xml로 합친다.
    받은 쪽과 0건 학교는 조사년도 폴더(kcue/<연도>/)에 남아 다시 묻지 않는다. 연도를 바꾸면 새로 받는다.
    일 트래픽 한도에 닿으면 받은 데까지 합치고 끝낸다."""
    need("DATA_GO_KR_SERVICE_KEY")
    universities = os.path.join(folder, "universities.xlsx")
    if not os.path.exists(universities):
        raise SystemExit("universities.xlsx가 없어 부를 학교 이름을 모릅니다")
    out = os.path.join(folder, "kcue", KCUE_YEAR)
    os.makedirs(out, exist_ok=True)
    no_data_path = os.path.join(out, "no-data.txt")
    no_data = set(open(no_data_path, encoding="utf-8").read().split("\n")) if os.path.exists(no_data_path) else set()
    names = university_names(universities)
    base = {"serviceKey": os.environ["DATA_GO_KR_SERVICE_KEY"], "svyYr": KCUE_YEAR}
    log(f"학교 이름 {len(names)}개(조사년도 {KCUE_YEAR})")
    files, limited = [], False
    for i, name in enumerate(names, 1):
        if name in no_data:
            continue
        try:
            got = paged("대교협 학과정보", URLS["kcue"], {**base, "schlKrnNm": name}, f"major-{name.replace(os.sep, '_')}", out, "xml", 999)
        except Limited:
            limited = True
            break
        if not got:
            no_data.add(name)
        files += got
        if i % 50 == 0:
            log(f"  {i}/{len(names)}개 학교")
    write(no_data_path, "\n".join(sorted(n for n in no_data if n)).encode("utf-8"))
    if not merge_xml(files, os.path.join(folder, "kcue", "departments-merged.xml"), drop=KCUE_DROP):
        raise SystemExit("대교협 학과정보를 한 건도 받지 못했습니다" + (" (일 트래픽 한도, 내일 다시)" if limited else ""))
    left = sum(1 for n in names if n not in no_data and not os.path.exists(os.path.join(out, f"major-{n}-1.xml")))
    log(f"대교협 학과정보 {len(files)}쪽 저장 · 0건 학교 {len(no_data)}개 · 남은 학교 {left}개")
    if limited:
        log("일 트래픽 한도에 닿아 여기까지 받았습니다. 내일 같은 명령으로 이어 받습니다.")


if __name__ == "__main__":
    try:
        what, folder = sys.argv[1], sys.argv[2]
        year = sys.argv[3] if len(sys.argv) > 3 else str(datetime.now(timezone.utc).astimezone().year)
        {
            "dart": lambda: dart(folder),
            "neis": lambda: neis(folder),
            "groups": lambda: groups(folder, year),
            "agencies": lambda: agencies(folder),
            "kcue": lambda: kcue(folder),
        }[what]()
    except SystemExit as e:
        if e.code not in (0, None):
            log(f"오류: {e.code}")
            sys.exit(1)
    except Exception as e:  # 주소에 키가 든 예외 메시지를 그대로 내지 않는다
        log(f"오류: {type(e).__name__}: {e}")
        sys.exit(1)
