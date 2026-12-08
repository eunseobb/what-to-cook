#!/usr/bin/env python3
"""Generate missing seed recipe thumbnails, back them up locally, and upload them to S3.

Originals live in generated_images/ (git-ignored) at the same path as their S3 key,
so the backup can be re-uploaded with `aws s3 sync` after the storage volume is reset.
"""
import argparse
import base64
import hashlib
import json
import os
import subprocess
from pathlib import Path
from urllib.request import Request, urlopen

ROOT = Path(__file__).resolve().parents[1]
RECIPES = ROOT / "backend/src/main/resources/seed/recipes.json"
BACKUP = ROOT / "generated_images"
PREFIX = "seed/recipes"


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


def upload():
    """Sync the backup to the bucket. Defaults match docker-compose (SeaweedFS)."""
    bucket = os.environ.get("STORAGE_BUCKET", "whattocook-images")
    env = {
        **os.environ,
        "AWS_ACCESS_KEY_ID": os.environ.get("STORAGE_ACCESS_KEY", "whattocook"),
        "AWS_SECRET_ACCESS_KEY": os.environ.get("STORAGE_SECRET_KEY", "whattocook-local"),
        "AWS_DEFAULT_REGION": os.environ.get("STORAGE_REGION", "us-east-1"),
    }
    endpoint = os.environ.get("STORAGE_ENDPOINT", "http://localhost:9000")
    aws = ["aws", "--endpoint-url", endpoint] if endpoint else ["aws"]
    if subprocess.run([*aws, "s3api", "head-bucket", "--bucket", bucket], env=env,
                      capture_output=True).returncode != 0:
        subprocess.run([*aws, "s3", "mb", f"s3://{bucket}"], env=env, check=True)
    subprocess.run([*aws, "s3", "sync", str(BACKUP / PREFIX), f"s3://{bucket}/{PREFIX}",
                    "--content-type", "image/jpeg"], env=env, check=True)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--generate", action="store_true", help="Call the paid image API.")
    parser.add_argument("--upload", action="store_true", help="Upload backed-up images to S3.")
    args = parser.parse_args()
    recipes = json.loads(RECIPES.read_text(encoding="utf-8"))
    missing = [
        recipe for recipe in recipes
        if not recipe.get("imageKey") or not (BACKUP / recipe["imageKey"]).is_file()
    ]
    print(f"{len(missing)} of {len(recipes)} recipes need thumbnails.", flush=True)

    if args.generate and missing:
        api_key = os.environ.get("OPENAI_API_KEY")
        if not api_key:
            parser.error("Set OPENAI_API_KEY before generating thumbnails.")
        (BACKUP / PREFIX).mkdir(parents=True, exist_ok=True)
        for recipe in missing:
            content = [recipe["title"], recipe["ingredients"], recipe["steps"]]
            digest = hashlib.sha256(json.dumps(content, ensure_ascii=False).encode()).hexdigest()[:24]
            key = f"{PREFIX}/{digest}.jpg"
            if not (BACKUP / key).exists():
                replace_file(BACKUP / key, generate(recipe, api_key))
            recipe["imageKey"] = key
            replace_file(RECIPES, (json.dumps(recipes, ensure_ascii=False, indent=2) + "\n").encode())
            print(f"{recipe['title']} → {key}", flush=True)

    if args.upload:
        upload()


if __name__ == "__main__":
    main()
