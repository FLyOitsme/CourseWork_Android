from copy import copy
from html import escape
from pathlib import Path
from PIL import Image as PILImage
from docx import Document
from docx.oxml.ns import qn
from docx.text.paragraph import Paragraph as DocxParagraph
from reportlab.lib import colors
from reportlab.lib.enums import TA_CENTER, TA_JUSTIFY, TA_LEFT, TA_RIGHT
from reportlab.lib.pagesizes import A4
from reportlab.lib.styles import ParagraphStyle
from reportlab.pdfbase import pdfmetrics
from reportlab.pdfbase.ttfonts import TTFont
from reportlab.platypus import SimpleDocTemplate, Paragraph, Table, TableStyle, Image, PageBreak

root=Path(r'C:/Users/FLyO/Documents/CourseWork_Android')
source=root/'output/docx/Итоговый отчет TechFix.docx'
out=root/'tmp/preview/TechFix-layout-proxy.pdf'
out.parent.mkdir(parents=True,exist_ok=True)
doc=Document(source)
pdfmetrics.registerFont(TTFont('TNR',r'C:/Windows/Fonts/times.ttf'))
pdfmetrics.registerFont(TTFont('TNR-Bold',r'C:/Windows/Fonts/timesbd.ttf'))
pdfmetrics.registerFontFamily('TNR',normal='TNR',bold='TNR-Bold')
cm=28.3464567
normal=ParagraphStyle('normal',fontName='TNR',fontSize=14,leading=21,alignment=TA_JUSTIFY,firstLineIndent=1.25*cm)
head=ParagraphStyle('head',parent=normal,fontName='TNR-Bold',leading=17,alignment=TA_LEFT,firstLineIndent=0,spaceBefore=12,spaceAfter=10,keepWithNext=True)
cap=ParagraphStyle('cap',fontName='TNR',fontSize=12,leading=13,alignment=TA_CENTER,spaceBefore=5,spaceAfter=10)
hint=ParagraphStyle('hint',fontName='TNR',fontSize=12,leading=15,alignment=TA_CENTER)
story=[]; title=True; image_no=0

def ptext(p):
    result=[]
    for r in p.runs:
        value=escape(r.text).replace('\n','<br/>')
        result.append(f'<b>{value}</b>' if r.bold else value)
    return ''.join(result) or ' '

def cell_content(cell):
    global image_no
    contents=[]; is_image=False
    for p in cell.paragraphs:
        for r in p.runs:
            for blip in r._r.xpath('.//a:blip'):
                is_image=True; image_no+=1
                part=doc.part.related_parts[blip.get(qn('r:embed'))]
                path=out.parent/f'embedded-{image_no}.png'; path.write_bytes(part.blob)
                with PILImage.open(path) as im: w,h=im.size
                contents.append(Image(str(path),width=5.5*cm,height=5.5*cm*h/w))
        if p.text:
            contents.append(Paragraph(ptext(p), cap if p.style.name=='Подпись рисунка' else hint))
    return contents, is_image

for block in doc.iter_inner_content():
    if isinstance(block,DocxParagraph):
        if block._p.xpath('.//w:br[@w:type="page"]'):
            story.append(PageBreak()); title=False; continue
        blips=block._p.xpath('.//a:blip')
        if blips:
            for blip in blips:
                image_no+=1
                part=doc.part.related_parts[blip.get(qn('r:embed'))]
                path=out.parent/f'embedded-{image_no}.png'; path.write_bytes(part.blob)
                with PILImage.open(path) as im: w,h=im.size
                story.append(Image(str(path),width=7*cm,height=7*cm*h/w,hAlign='CENTER'))
            continue
        style=head if block.style.name=='Heading 1' else cap if block.style.name=='Подпись рисунка' else normal
        if title:
            style=copy(normal)
            style.firstLineIndent=0
            style.alignment={1:TA_CENTER,2:TA_RIGHT}.get(block.alignment,TA_LEFT)
            style.spaceBefore=block.paragraph_format.space_before.pt if block.paragraph_format.space_before else 0
        story.append(Paragraph(ptext(block),style))
    else:
        cells=[]; image_flags=[]
        for cell in block.rows[0].cells:
            value,has_image=cell_content(cell)
            cells.append(value)
            image_flags.append(has_image)
        cols=len(cells)
        height=block.rows[0].height.pt if block.rows[0].height else None
        if cols==1:
            t=Table([cells],colWidths=[13.8*cm],rowHeights=[height] if height else None,hAlign='CENTER')
        else:
            t=Table([cells],colWidths=[8.15*cm,8.15*cm],rowHeights=[height] if height else None,hAlign='CENTER')
        styles=[('VALIGN',(0,0),(-1,-1),'MIDDLE'),('LEFTPADDING',(0,0),(-1,-1),5),('RIGHTPADDING',(0,0),(-1,-1),5)]
        for i,has_image in enumerate(image_flags):
            if not has_image:
                styles += [('BACKGROUND',(i,0),(i,0),colors.HexColor('#f5f5f5')),
                           ('BOX',(i,0),(i,0),0.5,colors.grey)]
        t.setStyle(TableStyle(styles))
        story.append(t)

def footer(canvas,document):
    if document.page>1:
        canvas.setFont('TNR',11)
        canvas.drawCentredString(A4[0]/2,1.2*cm,str(document.page))

SimpleDocTemplate(str(out),pagesize=A4,leftMargin=3*cm,rightMargin=1.5*cm,
                  topMargin=2*cm,bottomMargin=2*cm).build(story,onFirstPage=footer,onLaterPages=footer)
print(out)
