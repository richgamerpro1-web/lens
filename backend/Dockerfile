FROM python:3.13-slim

WORKDIR /srv
COPY requirements.txt .
RUN pip install --no-cache-dir -r requirements.txt
COPY scripts/download_model.py scripts/
RUN python scripts/download_model.py
COPY app app

RUN useradd --system lens && mkdir /data && chown lens /data
USER lens
ENV SOCIAL_LENS_DATA_DIR=/data
VOLUME /data
EXPOSE 8000
CMD ["uvicorn", "app.main:create_app", "--factory", "--host", "0.0.0.0", "--port", "8000"]
