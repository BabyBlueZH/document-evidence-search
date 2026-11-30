"""Verify the document revision flow in a real Chrome browser."""

import argparse
from pathlib import Path
from urllib.parse import urlsplit
from uuid import uuid4

from playwright.sync_api import expect, sync_playwright


def verify(url, screenshot_path):
    if urlsplit(url).hostname != "127.0.0.1":
        raise ValueError("The script uploads generated fixtures to a local demo instance.")
    fixtures = Path(__file__).resolve().parents[1] / "examples"
    with sync_playwright() as playwright:
        browser = playwright.chromium.launch(channel="chrome")
        page = browser.new_page(viewport={"width": 1280, "height": 920}, locale="zh-CN")
        page.goto(url)
        page.get_by_label("文档编号").fill("browser-" + uuid4().hex[:8])

        def upload(name, expected):
            page.locator("#file").set_input_files(fixtures / name)
            page.get_by_role("button", name="导入并建立索引").click()
            expect(page.locator("#import-status")).to_contain_text(expected)

        def search():
            page.get_by_label("搜索词").fill("提交退换货申请")
            page.get_by_role("button", name="查找", exact=True).click()
            expect(page.locator("#results li")).to_have_count(1)

        upload("returns-policy-v1.txt", "已建立索引")
        upload("returns-policy-v1.txt", "内容相同")
        search()
        expect(page.locator("#results li")).to_contain_text("七日内")
        upload("returns-policy-v2.txt", "已建立索引")
        search()
        expect(page.locator("#results li")).to_contain_text("十五日内")
        expect(page.locator("#results li")).to_contain_text("SHA-256")
        page.set_viewport_size({"width": 390, "height": 844})
        assert page.evaluate("document.documentElement.scrollWidth <= innerWidth")
        if screenshot_path:
            page.set_viewport_size({"width": 1280, "height": 920})
            screenshot_path.parent.mkdir(parents=True, exist_ok=True)
            page.screenshot(path=screenshot_path, full_page=True)
        browser.close()
    print("PASS: import, identical file replay, atomic revision replacement, evidence and mobile layout")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--url", default="http://127.0.0.1:8095")
    parser.add_argument("--screenshot", type=Path)
    args = parser.parse_args()
    verify(args.url, args.screenshot)
