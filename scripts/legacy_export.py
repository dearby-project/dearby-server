#!/usr/bin/env python3
"""옛 Dearby 운영 DB에서 가져오기 입력을 뽑는다(#238, docs/import-legacy.md).

쓰기: python3 -I scripts/legacy_export.py <컨테이너> <DB 사용자> <DB 이름> [받을 폴더(기본 ~/dearby-import/legacy)]

옛 DB(PostgreSQL 컨테이너)를 `docker exec … psql`로 읽기만 한다. 받을 폴더에 legacy.json과 images/(로고 · 커버 파일)를 만든다.
조직 · 프로그램 · 활동과 그에 딸린 일정 · 태그 · 로고 · 커버만 뽑는다. 사용자 · 프로필 · 명함 · 수집 기록 · 임베딩은 뽑지 않는다.
고르기(초안 · 지운 일정 · 수집 기준)는 서버의 가져오기가 하므로 여기서는 거르지 않고 그대로 뽑는다.
"""
import base64
import json
import pathlib
import subprocess
import sys

SEOUL = "Asia/Seoul"  # 새 서버의 날짜 · 시각은 한국 시각의 벽시계다

ORGANIZATIONS = """
select coalesce(json_agg(json_build_object(
  'id', o.id, 'parentId', o.parent_organization_id, 'name', o.name, 'nameEn', o.name_en,
  'brandColor', (select l.brand_color from organization_logos l where l.organization_id = o.id)
) order by o.id), '[]') from organizations o
"""

PROGRAMS = """
select coalesce(json_agg(json_build_object(
  'id', p.id, 'organizationId', p.organization_id, 'name', p.name, 'nameEn', p.name_en, 'category', p.category,
  'websiteUrl', (select s.official_url from program_collection_settings s where s.program_id = p.id),
  'tags', (select coalesce(json_agg(t.name order by pt.position, t.id), '[]')
           from program_tags pt join tags t on t.id = pt.tag_id where pt.program_id = p.id),
  'brandColor', (select l.brand_color from program_logos l where l.program_id = p.id),
  'coverEnabled', (select c.enabled from program_covers c where c.program_id = p.id)
) order by p.id), '[]') from programs p
"""

ACTIVITIES = f"""
select coalesce(json_agg(json_build_object(
  'id', a.id, 'programId', a.program_id, 'name', a.name, 'nameEn', a.name_en,
  'publicationStatus', a.publication_status, 'officialSource', a.official_source,
  'participationType', a.participation_type, 'category', a.category,
  'description', a.description, 'hook', a.hook, 'highlights', a.highlights,
  'location', a.location, 'cost', a.cost, 'audience', a.audience,
  'officialUrl', a.official_url, 'applicationUrl', a.application_url,
  'schedules', (select coalesce(json_agg(json_build_object(
      'id', s.id, 'slot', s.slot, 'phase', s.phase, 'kind', s.kind, 'title', s.title, 'timeType', s.time_type,
      'startAt', to_char(s.start_at at time zone '{SEOUL}', 'YYYY-MM-DD"T"HH24:MI'),
      'endAt', to_char(s.end_at at time zone '{SEOUL}', 'YYYY-MM-DD"T"HH24:MI'),
      'startDate', s.start_date, 'endDateExclusive', s.end_date_exclusive, 'dateLabel', s.date_label,
      'placeName', s.address_line1, 'address', s.address_line2, 'lat', s.lat, 'lng', s.lng,
      'recurrence', s.recurrence, 'curatedDeleted', s.curated_deleted,
      'sessionCount', (select count(*) from schedule_sessions ss where ss.schedule_id = s.id)
    ) order by s.sequence, s.id), '[]') from schedules s where s.activity_id = a.id)
) order by a.id), '[]') from activities a
"""

# 표, id 칸, 파일 이름 앞머리
IMAGES = [
    ("organization_logos", "organization_id", "organization-logo"),
    ("program_logos", "program_id", "program-logo"),
    ("program_covers", "program_id", "program-cover"),
]
EXTENSIONS = {"image/png": "png", "image/jpeg": "jpg", "image/webp": "webp"}


def main():
    if len(sys.argv) < 4:
        sys.exit(__doc__)
    container, user, database = sys.argv[1:4]
    folder = pathlib.Path(sys.argv[4] if len(sys.argv) > 4 else "~/dearby-import/legacy").expanduser()

    def query(sql):
        command = ["docker", "exec", "-i", container, "psql", "-U", user, "-d", database, "-X", "-A", "-t", "-q"]
        return subprocess.run(command, input=sql, capture_output=True, text=True, check=True).stdout

    (folder / "images").mkdir(parents=True, exist_ok=True)
    images = {}
    for table, id_column, prefix in IMAGES:
        # base64는 76자마다 줄이 바뀌므로 줄바꿈을 지워 한 줄에 한 행으로 받는다
        rows = query(
            f"select {id_column}, content_type, translate(encode(data, 'base64'), E'\\n', '') from {table} order by 1"
        )
        for line in rows.splitlines():
            legacy_id, content_type, data = line.split("|")
            extension = EXTENSIONS.get(content_type)
            if extension is None:
                print(f"건너뜀(모르는 종류 {content_type}): {table} {legacy_id}")
                continue
            name = f"{prefix}-{legacy_id}.{extension}"
            (folder / "images" / name).write_bytes(base64.b64decode(data))
            images[(prefix, int(legacy_id))] = name

    organizations = json.loads(query(ORGANIZATIONS))
    programs = json.loads(query(PROGRAMS))
    activities = json.loads(query(ACTIVITIES))
    for organization in organizations:
        organization["logoFile"] = images.get(("organization-logo", organization["id"]))
    for program in programs:
        program["logoFile"] = images.get(("program-logo", program["id"]))
        program["coverFile"] = images.get(("program-cover", program["id"]))

    exported = {"organizations": organizations, "programs": programs, "activities": activities}
    (folder / "legacy.json").write_text(json.dumps(exported, ensure_ascii=False, indent=1), encoding="utf-8")
    schedules = sum(len(activity["schedules"]) for activity in activities)
    print(
        f"{folder}/legacy.json: 조직 {len(organizations)} · 프로그램 {len(programs)} · 활동 {len(activities)}"
        f" · 일정 {schedules} · 이미지 {len(images)}"
    )


if __name__ == "__main__":
    main()
