#!/usr/bin/env python3
"""Generate missing seed recipe thumbnails and link them in recipes.json."""
import argparse
import base64
import hashlib
import json
import os
from pathlib import Path
from urllib.request import Request, urlopen

ROOT = Path(__file__).resolve().parents[1]
RECIPES = ROOT / "backend/src/main/resources/seed/recipes.json"
PUBLIC = ROOT / "frontend/public"
IMAGES = PUBLIC / "recipe-thumbnails"


def generate(recipe, api_key):
    ingredients = ", ".join(
        f"{item['name']} {item.get('quantity', '')}{item.get('unit') or ''}"
        for item in recipe["ingredients"]
    )
    steps = "\n".join(recipe["steps"])
    prompt = (
        "Create one photorealistic 3:2 thumbnail of this exact finished home-cooked dish. "
        "Use the recipe's final texture, cut sizes, broth, sauce, and plating. "
        "Do not add ingredients, garnishes, or side dishes absent from the recipe. "
        "Use natural daylight, a simple neutral table, a centered plate or bowl, "
        "and a 45-degree camera angle. No text, hands, collage, or raw ingredients.\n"
        f"Dish: {recipe['title']}\nIngredients: {ingredients}\nSteps:\n{steps}"
    )
    request = Request(
        "https://api.openai.com/v1/images/generations",
        data=json.dumps({
            "model": "gpt-image-1",
            "prompt": prompt,
            "size": "1536x1024",
            "quality": "medium",
            "output_format": "jpeg",
            "output_compression": 80,
        }).encode(),
        headers={"Authorization": f"Bearer {api_key}", "Content-Type": "application/json"},
    )
    with urlopen(request, timeout=240) as response:
        return base64.b64decode(json.load(response)["data"][0]["b64_json"], validate=True)


def replace_file(path, data):
    temporary = path.with_suffix(path.suffix + ".tmp")
    temporary.write_bytes(data)
    temporary.replace(path)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--generate", action="store_true", help="Call the paid image API.")
    args = parser.parse_args()
    recipes = json.loads(RECIPES.read_text(encoding="utf-8"))
    missing = [
        recipe for recipe in recipes
        if not recipe.get("mainImageUrl")
        or not (PUBLIC / recipe["mainImageUrl"].lstrip("/")).is_file()
    ]
    print(f"{len(missing)} of {len(recipes)} recipes need thumbnails.", flush=True)
    if not args.generate or not missing:
        return

    api_key = os.environ.get("OPENAI_API_KEY")
    if not api_key:
        parser.error("Set OPENAI_API_KEY before generating thumbnails.")

    IMAGES.mkdir(parents=True, exist_ok=True)
    for recipe in missing:
        content = [recipe["title"], recipe["ingredients"], recipe["steps"]]
        digest = hashlib.sha256(json.dumps(content, ensure_ascii=False).encode()).hexdigest()[:24]
        image = IMAGES / f"{digest}.jpg"
        if not image.exists():
            replace_file(image, generate(recipe, api_key))
        recipe["mainImageUrl"] = "/" + image.relative_to(PUBLIC).as_posix()
        replace_file(RECIPES, (json.dumps(recipes, ensure_ascii=False, indent=2) + "\n").encode())
        print(f"{recipe['title']} → {recipe['mainImageUrl']}", flush=True)


if __name__ == "__main__":
    main()
